package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room as AndroidRoom
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaybackEventEntity
import com.example.data.repository.MusicRepository
import com.example.model.Artist
import com.example.model.MemberStatus
import com.example.model.Participant
import com.example.model.Room
import com.example.model.Track
import com.example.service.PlaybackService
import com.example.service.analytics.AnalyticsEngine
import com.example.service.analytics.AnalyticsRepository
import com.example.service.analytics.WrappedReport
import com.example.service.integrations.RealtimeRoomService
import com.example.service.integrations.RemotePlaybackState
import com.example.service.integrations.RoomEvent
import com.example.service.integrations.RoomInvitePreview
import com.example.service.integrations.TogetherInviteLinks
import com.example.ui.screens.analytics.ReceiptBitmapExporter
import com.example.ui.screens.analytics.WrappedSlideKind
import com.example.ui.screens.analytics.buildWrappedSlides
import com.example.ui.screens.analytics.extractReadableAccentColor
import com.example.ui.screens.analytics.formatMeasuredDuration
import com.example.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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
import java.util.Calendar

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLinksRecapWrappedRegressionTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = AndroidRoom.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        db.close()
    }

    private fun eventAt(
        videoId: String,
        title: String,
        artist: String,
        album: String = "Midnight LP",
        artwork: String = "https://img.example.com/$videoId.jpg",
        year: Int = 2026,
        monthZeroBased: Int = Calendar.DECEMBER,
        day: Int = 1,
        hour: Int = 21,
        listenedMs: Long = 180_000L,
        completed: Boolean = true
    ): PlaybackEventEntity {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 10)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return PlaybackEventEntity(
            videoId = videoId,
            title = title,
            artist = artist,
            artistId = "UC_artist_${artist.replace(" ", "_")}",
            album = album,
            albumId = "MPREb_${album.replace(" ", "_")}",
            artwork = artwork,
            releaseYear = "2025",
            startedAtMs = cal.timeInMillis,
            listenedMs = listenedMs,
            completed = completed,
            userId = "usr_1"
        )
    }

    @Test
    fun `together room code normalization and legacy link safety reject url auto-join cleanly`() {
        assertEquals("FM-2269", TogetherInviteLinks.normalizeRoomCode("  fm-2269  "))
        assertEquals("FM-2269", TogetherInviteLinks.normalizeRoomCode("2269"))
        assertEquals("FM-2269", TogetherInviteLinks.normalizeRoomCode("fm 2269"))
        assertEquals("", TogetherInviteLinks.normalizeRoomCode("!@"))

        val httpsJoin = TogetherInviteLinks.parseLegacyInviteNotice("https://flinsmusicbackend.onrender.com/join?code=FM-2269")
        assertNotNull(httpsJoin)
        assertEquals("FM-2269", httpsJoin?.hintCode)

        val customAnyfy = TogetherInviteLinks.parseLegacyInviteNotice("anyfy://together?code=FM-1122")
        assertNotNull(customAnyfy)
        assertEquals("FM-1122", customAnyfy?.hintCode)

        assertNull(TogetherInviteLinks.parseLegacyInviteNotice("https://example.com/other"))
    }

    @Test
    fun `mainViewModel deep link flow handles same room, deduplication, and switching active rooms`() = runTest(testDispatcher) {
        val activeRoomFlow = MutableStateFlow<Room?>(
            Room(
                id = "room_old",
                code = "FM-1001",
                name = "Old Party",
                hostId = "host_1",
                hostName = "Host",
                isPublic = true,
                participants = listOf(Participant(id = "host_1", name = "Host", avatarColorHex = "#FFF", isHost = true))
            )
        )
        var leaveCalls = 0
        var lastJoinedCode: String? = null
        val fakeRealtime = object : RealtimeRoomService {
            override val activeRoom: Flow<Room?> = activeRoomFlow
            override var onMemberJoinedListener: ((String) -> Unit)? = null
            override fun isHost(): Boolean = false
            override suspend fun createRoom(name: String, isPublic: Boolean, hostName: String) = Result.failure<Room>(IllegalStateException())
            override suspend fun joinRoom(code: String, participantName: String): Result<Room> {
                lastJoinedCode = code
                val joined = Room(
                    id = "room_new",
                    code = code,
                    name = "New Party",
                    hostId = "host_2",
                    hostName = "Host2",
                    isPublic = true,
                    participants = emptyList()
                )
                activeRoomFlow.value = joined
                return Result.success(joined)
            }
            override suspend fun leaveRoom(): Result<Unit> {
                leaveCalls++
                activeRoomFlow.value = null
                return Result.success(Unit)
            }
            override suspend fun sendRoomEvent(event: RoomEvent) = Result.success(Unit)
            override suspend fun syncPlayback(state: RemotePlaybackState) = Result.success(Unit)
            override suspend fun updateMemberStatus(status: MemberStatus) = Result.success(Unit)
        }

        var failNextPreview = false
        val repo = MusicRepository(db.musicDao())
        val vm = MainViewModel(
            repository = repo,
            playbackService = PlaybackService(),
            realtimeService = fakeRealtime,
            invitePreviewFetcher = { code, _ ->
                if (failNextPreview) {
                    Result.failure(IllegalStateException("Room not found or has ended."))
                } else {
                    Result.success(
                        RoomInvitePreview(
                            code = code,
                            name = "New Party",
                            hostName = "Host2",
                            participantCount = 2,
                            maxParticipants = 10,
                            isVerifiedRemote = true
                        )
                    )
                }
            }
        )
        runCurrent()

        // Legacy deep links must NEVER auto-create sessions or open join preview dialogs
        vm.handleDeepLinkUri("https://flinsmusicbackend.onrender.com/join?code=FM-2269", isSignedIn = true)
        runCurrent()
        assertNull(vm.pendingRoomInvite.value)
        assertTrue(vm.userMessage.value?.contains("FM-2269") == true)

        // Same room manual lookup must NOT prompt replacement preview
        vm.lookupRoomByCode("FM-1001", isSignedIn = true)
        assertNull(vm.pendingRoomInvite.value)

        // Different room code validates with backend and sets replacingActiveRoomName
        vm.lookupRoomByCode("  fm-2269 ", isSignedIn = true)
        runCurrent()
        val pending = vm.pendingRoomInvite.value
        assertNotNull(pending)
        assertEquals("FM-2269", pending!!.code)
        assertEquals("Old Party", pending.replacingActiveRoomName)
        assertFalse(pending.isLoading)

        // Confirming switches cleanly: leaves old room then joins FM-2269
        vm.confirmPendingRoomInvite()
        runCurrent()
        assertEquals(1, leaveCalls)
        assertEquals("FM-2269", lastJoinedCode)
        assertNull(vm.pendingRoomInvite.value)

        // Invalid/expired remote lookup reports joinErrorMessage cleanly without triggering Socket.IO join
        failNextPreview = true
        vm.lookupRoomByCode("FM-9999", isSignedIn = true)
        runCurrent()
        assertEquals("Room not found or has ended.", vm.joinErrorMessage.value)
        assertNull(vm.pendingRoomInvite.value)
        assertEquals("FM-2269", lastJoinedCode)
    }

    @Test
    fun `monthly recap avoids 1m inflation, excludes generic albums, never fakes artist photos, and tracks streaks`() = runBlocking {
        val repo = AnalyticsRepository(db.musicDao())
        val shortTrack = Track(
            id = "yt_short_001",
            title = "Forty Five Seconds",
            artist = "Real Artist",
            artistId = "UC_real_artist",
            album = "Single",
            albumId = "alb_single",
            artwork = "https://img.example.com/track_cover.jpg",
            durationSeconds = 45
        )
        // Same session updated -> must upsert rather than double-count
        assertTrue(repo.recordListeningSession("usr_1", shortTrack, startedAtMs = 1_700_000_000_000L, listenedMs = 20_000L))
        assertTrue(repo.recordListeningSession("usr_1", shortTrack, startedAtMs = 1_700_000_000_000L, listenedMs = 45_000L))
        val saved = repo.getAllEvents("usr_1")
        assertEquals(1, saved.size)
        assertEquals(45_000L, saved[0].listenedMs)

        val subMinuteRecap = AnalyticsEngine.buildMonthlyRecap(
            listOf(
                eventAt(
                    videoId = "yt_short_001",
                    title = "Forty Five Seconds",
                    artist = "Real Artist",
                    album = "Unknown Album",
                    day = 2,
                    listenedMs = 45_000L,
                    completed = false
                )
            ),
            year = 2026,
            monthZeroBased = Calendar.DECEMBER
        )
        assertEquals(0, subMinuteRecap.totalMinutes)
        assertEquals(45, subMinuteRecap.totalSeconds)
        assertEquals(0, subMinuteRecap.topTracks.first().minutes)
        assertEquals(45, subMinuteRecap.topTracks.first().totalSeconds)
        assertEquals("<1m", formatMeasuredDuration(0, 45))
        // Track artwork must NEVER leak into artist entry when artist portrait isn't known
        assertEquals("", subMinuteRecap.topArtists.first().artwork)
        // Generic placeholder album names excluded
        assertTrue(subMinuteRecap.topAlbums.isEmpty())

        // Streak & daily rhythm check
        val events = listOf(
            eventAt("s1", "One", "Artist A", day = 1, listenedMs = 180_000L),
            eventAt("s2", "Two", "Artist A", day = 2, listenedMs = 240_000L),
            eventAt("s1", "One", "Artist A", day = 3, listenedMs = 300_000L)
        )
        val streakRecap = AnalyticsEngine.buildMonthlyRecap(events, year = 2026, monthZeroBased = Calendar.DECEMBER)
        assertEquals(3, streakRecap.longestStreakDays)
        assertEquals("Dec 3, 2026", streakRecap.peakDayDateLabel)
        assertEquals(12, streakRecap.totalMinutes)
        assertTrue(streakRecap.dailyMinutes.any { it.dayOfMonth == 3 && it.minutes == 5 })
    }

    @Test
    fun `yearly wrapped builds conditional slides up to 12 and omits missing sections cleanly`() {
        val minimalReport = WrappedReport(
            year = 2026,
            hasEnoughData = true,
            totalPlays = 6,
            totalMinutes = 18,
            activeDays = 2,
            uniqueArtists = 2,
            uniqueSongs = 3,
            topArtist = com.example.service.analytics.RankedItemStat("a1", "Artist A", "3 tracks", "", 6, 18),
            topSongs = listOf(com.example.service.analytics.RankedItemStat("t1", "Song 1", "Artist A", "", 4, 12)),
            topArtists = listOf(com.example.service.analytics.RankedItemStat("a1", "Artist A", "3 tracks", "", 6, 18)),
            topAlbum = null,
            topAlbums = emptyList(),
            monthlyMinutes = emptyList(),
            mostActiveDayLabel = "Wednesday",
            peakDayDateLabel = "Dec 2"
        )
        val sparseSlides = buildWrappedSlides(minimalReport)
        assertFalse(sparseSlides.contains(WrappedSlideKind.TOP_ALBUM))
        assertFalse(sparseSlides.contains(WrappedSlideKind.MONTHLY_TIMELINE))

        val richEvents = List(6) { idx ->
            eventAt(
                videoId = "trk_$idx",
                title = "Track $idx",
                artist = "Artist ${idx % 3}",
                album = "Record ${idx % 2}",
                day = idx + 1,
                listenedMs = 180_000L
            )
        }
        val richReport = AnalyticsEngine.buildWrappedReport(richEvents, 2026)
        val fullSlides = buildWrappedSlides(richReport)
        assertEquals(12, fullSlides.size)
        assertTrue(fullSlides.contains(WrappedSlideKind.TOP_SONG))
        assertTrue(fullSlides.contains(WrappedSlideKind.TOP_ARTIST))
        assertTrue(fullSlides.contains(WrappedSlideKind.TOP_ALBUM))
        assertTrue(fullSlides.contains(WrappedSlideKind.MONTHLY_TIMELINE))
    }

    @Test
    fun `wrapped bitmap exporter and accent color extraction work safely off main thread`() = runBlocking {
        val sampleBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 130, 210))
        }
        val extracted = extractReadableAccentColor(sampleBmp)
        assertTrue(extracted.blue > extracted.red)

        val report = AnalyticsEngine.buildWrappedReport(
            List(5) { idx ->
                eventAt("trk_$idx", "Track $idx", "Artist $idx", album = "Album $idx", artwork = "", day = idx + 1, listenedMs = 180_000L)
            },
            2026
        )
        val card = ReceiptBitmapExporter.renderWrappedCardWithArtworkBitmap(
            context = context,
            report = report,
            userName = "Gaurav",
            slideKind = "TOP_SONG",
            slideIndex = 3
        )
        assertEquals(1080, card.width)
        assertEquals(1350, card.height)
    }

    @Test
    fun `mainViewModel openSongDetails resolves top song telemetry metadata accurately`() = runTest(testDispatcher) {
        val repo = MusicRepository(db.musicDao())
        val track = Track(
            id = "yt_detail_1",
            title = "Midnight Echo",
            artist = "Nova Pulse",
            artistId = "UC_nova",
            album = "Neon Horizon",
            albumId = "MPREb_neon",
            artwork = "https://img.example.com/neon.jpg",
            durationSeconds = 212
        )
        repo.registerTrack(track)

        val vm = MainViewModel(repository = repo, playbackService = PlaybackService())
        runCurrent()

        vm.openSongDetails("yt_detail_1")
        assertNotNull(vm.activeSongDetails.value)
        assertEquals("Midnight Echo", vm.activeSongDetails.value?.title)
        assertEquals("Nova Pulse", vm.activeSongDetails.value?.artist)

        vm.closeSongDetails()
        assertNull(vm.activeSongDetails.value)
    }
}
