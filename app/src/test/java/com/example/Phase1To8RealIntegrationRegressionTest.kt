package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaybackEventEntity
import com.example.data.local.entity.UserEntity
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Track
import com.example.service.analytics.AnalyticsEngine
import com.example.service.analytics.AnalyticsRange
import com.example.service.analytics.AnalyticsRepository
import com.example.service.integrations.TogetherInviteLinks
import com.example.service.integrations.ytmusic.YtAccount
import com.example.service.integrations.ytmusic.YtAlbum
import com.example.service.integrations.ytmusic.YtArtist
import com.example.service.integrations.ytmusic.YtHomeShelf
import com.example.service.integrations.ytmusic.YtMusicParser
import com.example.service.integrations.ytmusic.YtMusicService
import com.example.service.integrations.ytmusic.YtPlaylist
import com.example.service.integrations.ytmusic.YtSearchResult
import com.example.service.integrations.ytmusic.YtTrack
import com.example.service.radio.PersonalizedAutoplayEngine
import com.example.ui.screens.analytics.ReceiptBitmapExporter
import com.example.viewmodel.AdminDashboardViewModel
import com.example.data.repository.MusicRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase1To8RealIntegrationRegressionTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking<Unit> {
            db.musicDao().insertOrUpdateUser(UserEntity(id = "me", name = "Listener"))
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun fakeYtService(
        authenticated: Boolean = true,
        likedTracks: List<YtTrack> = emptyList(),
        likeShouldFail: Boolean = false,
        radioTracks: Map<String, List<YtTrack>> = emptyMap(),
        albumLookupResult: YtAlbum? = null,
        summaryArtist: YtArtist? = null,
        fullArtist: YtArtist? = null
    ): YtMusicService = object : YtMusicService {
        override fun isUserAuthenticated(): Boolean = authenticated
        override suspend fun search(query: String): Result<YtSearchResult> = Result.success(YtSearchResult())
        override suspend fun getHomeShelves(): Result<List<YtHomeShelf>> = Result.success(emptyList())
        override suspend fun getArtist(browseId: String): Result<YtArtist> =
            fullArtist?.let { Result.success(it) } ?: Result.failure(IllegalStateException("No artist"))
        override suspend fun getArtistSummary(browseId: String): Result<YtArtist> =
            summaryArtist?.let { Result.success(it) } ?: getArtist(browseId)
        override suspend fun getAlbum(browseId: String): Result<YtAlbum> =
            albumLookupResult?.let { Result.success(it) } ?: Result.failure(IllegalStateException("No album"))
        override suspend fun getPlaylist(playlistId: String, continuationToken: String?): Result<YtPlaylist> =
            Result.success(YtPlaylist(id = playlistId, title = "Playlist"))
        override suspend fun getLikedSongs(continuationToken: String?): Result<YtPlaylist> =
            if (!authenticated) Result.failure(IllegalStateException("Auth required"))
            else Result.success(YtPlaylist(id = "VLLM", title = "Liked Music", tracks = likedTracks))
        override suspend fun likeSong(videoId: String): Result<Boolean> =
            if (likeShouldFail) Result.failure(IllegalStateException("Remote like rejected")) else Result.success(true)
        override suspend fun unlikeSong(videoId: String): Result<Boolean> =
            if (likeShouldFail) Result.failure(IllegalStateException("Remote unlike rejected")) else Result.success(true)
        override suspend fun getRadioTracks(videoId: String): Result<List<YtTrack>> =
            Result.success(radioTracks[videoId].orEmpty())
    }

    @Test
    fun `phase 1 liked songs preserve order and remote like failure rolls back room state`() = runBlocking {
        val orderedYtmTracks = listOf(
            YtTrack(id = "yt_VidOne11111", title = "First Liked", artist = "Artist 1", durationSeconds = 215),
            YtTrack(id = "yt_VidTwo22222", title = "Second Liked", artist = "Artist 2", durationSeconds = 190),
            YtTrack(id = "yt_VidThree333", title = "Third Liked", artist = "Artist 3", durationSeconds = 240)
        )
        val serviceOk = fakeYtService(authenticated = true, likedTracks = orderedYtmTracks, likeShouldFail = false)
        val repo = MusicRepository(db.musicDao(), ytMusicService = serviceOk)
        repo.setCurrentUserId("yt_u1")

        val syncRes = repo.syncYouTubeMusicLibrary(serviceOk, "yt_u1")
        assertTrue(syncRes.isSuccess)

        val likedOrdered = repo.likedTracks.first { it.size == 3 }
        assertEquals(listOf("yt_VidOne11111", "yt_VidTwo22222", "yt_VidThree333"), likedOrdered.map { it.id })

        // Now test remote failure rollback when toggling like
        val failingService = fakeYtService(authenticated = true, likedTracks = orderedYtmTracks, likeShouldFail = true)
        val toggleRes = repo.toggleLikeResult("yt_VidFour4444", "yt_u1", failingService)
        assertTrue(toggleRes.isFailure)
        val afterRollback = repo.likedTrackIds.first()
        assertFalse(afterRollback.contains("yt_VidFour4444"))
    }

    @Test
    fun `phase 3 generic album title and playlist IDs do not fetch unrelated collections`() = runBlocking {
        var searchCalled = false
        val service = object : YtMusicService {
            override suspend fun search(query: String): Result<YtSearchResult> {
                searchCalled = true
                return Result.success(YtSearchResult())
            }
            override suspend fun getHomeShelves(): Result<List<YtHomeShelf>> = Result.success(emptyList())
            override suspend fun getArtist(browseId: String): Result<YtArtist> = Result.failure(IllegalStateException("unused"))
            override suspend fun getAlbum(browseId: String): Result<YtAlbum> = Result.failure(IllegalStateException("playlist not album"))
            override suspend fun getPlaylist(playlistId: String, continuationToken: String?): Result<YtPlaylist> = Result.success(YtPlaylist(id = playlistId, title = ""))
        }
        val repo = MusicRepository(db.musicDao(), ytMusicService = service)

        val singleFallback = Album(id = "alb_yt", title = "Single", artist = "Tester", artwork = "")
        val playlistMisrouted = Album(id = "VLPL1234567890", title = "Some Random List", artist = "Tester", artwork = "")

        assertNull(repo.fetchYtAlbum("alb_yt", "Single", fallbackAlbum = singleFallback))
        assertNull(repo.fetchYtAlbum("VLPL1234567890", "Some Random List", fallbackAlbum = playlistMisrouted))
        assertFalse("Generic 'Single' fallback must never search and open unrelated albums", searchCalled)
    }

    @Test
    fun `phase 4 artist summary loads fast without waiting for full discography`() = runBlocking {
        val summary = YtArtist(
            id = "UCartist123",
            name = "AR Rahman",
            artwork = "https://img/art.jpg",
            topTracks = listOf(YtTrack(id = "yt_Abc12345678", title = "Kun Faya Kun", artist = "AR Rahman", durationSeconds = 470)),
            albums = emptyList()
        )
        val full = summary.copy(
            albums = listOf(YtAlbum(id = "MPRE123", title = "Rockstar", artist = "AR Rahman", artwork = "https://img/alb.jpg"))
        )
        val service = fakeYtService(summaryArtist = summary, fullArtist = full)
        val repo = MusicRepository(db.musicDao(), ytMusicService = service)

        val stage1 = repo.fetchYtArtistSummary("UCartist123", "AR Rahman")
        assertNotNull(stage1)
        assertEquals(1, stage1!!.tracks.size)
        assertTrue(stage1.albums.isEmpty())

        val stage2 = repo.fetchYtArtist("UCartist123", "AR Rahman")
        assertNotNull(stage2)
        assertEquals(1, stage2!!.albums.size)
    }

    @Test
    fun `phase 5 duration parser rejects bare track index 3, parses fixedColumn and hh mm ss, and formats unknown cleanly`() {
        assertEquals(0, YtMusicParser.parseDurationSeconds("3"))
        assertEquals(0, YtMusicParser.parseDurationSeconds("12"))
        assertEquals(205, YtMusicParser.parseDurationSeconds("3:25"))
        assertEquals(3723, YtMusicParser.parseDurationSeconds("1:02:03"))
        assertEquals(195, YtMusicParser.parseDurationSeconds("PT3M15S"))

        val unknownTrack = Track(id = "yt_x", title = "Unknown Len", artist = "A", artwork = "", durationSeconds = 0)
        assertEquals("--:--", unknownTrack.durationFormatted)

        val hourTrack = Track(id = "yt_h", title = "Long Set", artist = "A", artwork = "", durationSeconds = 3723)
        assertEquals("1:02:03", hourTrack.durationFormatted)

        // Check musicResponsiveListItemFixedColumnRenderer duration parsing in playlist response
        val root = JSONObject().put(
            "contents",
            JSONObject().put(
                "singleColumnBrowseResultsRenderer",
                JSONObject().put(
                    "tabs",
                    JSONArray().put(
                        JSONObject().put(
                            "tabRenderer",
                            JSONObject().put(
                                "content",
                                JSONObject().put(
                                    "sectionListRenderer",
                                    JSONObject().put(
                                        "contents",
                                        JSONArray().put(
                                            JSONObject().put(
                                                "musicPlaylistShelfRenderer",
                                                JSONObject().put(
                                                    "contents",
                                                    JSONArray().put(
                                                        JSONObject().put(
                                                            "musicResponsiveListItemRenderer",
                                                            JSONObject()
                                                                .put(
                                                                    "playlistItemData",
                                                                    JSONObject().put("videoId", "dQw4w9WgXcQ")
                                                                )
                                                                .put(
                                                                    "flexColumns",
                                                                    JSONArray()
                                                                        .put(
                                                                            JSONObject().put(
                                                                                "musicResponsiveListItemFlexColumnRenderer",
                                                                                JSONObject().put(
                                                                                    "text",
                                                                                    JSONObject().put(
                                                                                        "runs",
                                                                                        JSONArray().put(JSONObject().put("text", "Real Track"))
                                                                                    )
                                                                                )
                                                                            )
                                                                        )
                                                                        .put(
                                                                            JSONObject().put(
                                                                                "musicResponsiveListItemFlexColumnRenderer",
                                                                                JSONObject().put(
                                                                                    "text",
                                                                                    JSONObject().put(
                                                                                        "runs",
                                                                                        JSONArray().put(JSONObject().put("text", "Real Artist"))
                                                                                    )
                                                                                )
                                                                            )
                                                                        )
                                                                )
                                                                .put(
                                                                    "fixedColumns",
                                                                    JSONArray().put(
                                                                        JSONObject().put(
                                                                            "musicResponsiveListItemFixedColumnRenderer",
                                                                            JSONObject().put(
                                                                                "text",
                                                                                JSONObject().put(
                                                                                    "runs",
                                                                                    JSONArray().put(JSONObject().put("text", "4:12"))
                                                                                )
                                                                            )
                                                                        )
                                                                    )
                                                                )
                                                        )
                                                    )
                                                )
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            )
        )
        val parsed = YtMusicParser.parsePlaylistResponse(root, "PLtest")
        assertEquals(1, parsed.tracks.size)
        assertEquals(252, parsed.tracks.first().durationSeconds)

        // Room duration back-update preserves valid durations and fills 0s durations
        runBlocking {
            val repo = MusicRepository(db.musicDao(), ytMusicService = fakeYtService())
            repo.registerTrack(unknownTrack)
            repo.updateTrackDurationIfUnknown(unknownTrack.id, 265)
            assertEquals(265, db.musicDao().getTrackMetadataById(unknownTrack.id)?.durationSeconds)
        }
    }

    @Test
    fun `phase 2 wrapped and recap provide top 10 stats, local TZ streaks, discovery breakdown and export bitmaps`() = runBlocking {
        val repo = AnalyticsRepository(db.musicDao())
        val track = Track(id = "yt_Sess111111", title = "Midnight", artist = "Anuv", album = "Alibi", artwork = "", durationSeconds = 200)
        // Same startedAtMs flushed twice merges progress without inflating play counts
        assertTrue(repo.recordListeningSession("yt_u1", track, startedAtMs = 50_000L, listenedMs = 60_000L))
        assertTrue(repo.recordListeningSession("yt_u1", track, startedAtMs = 50_000L, listenedMs = 170_000L))
        val stored = repo.getAllEvents("yt_u1")
        assertEquals(1, stored.size)
        assertEquals(170_000L, stored.first().listenedMs)
        assertTrue(stored.first().completed)

        val cal = Calendar.getInstance()
        val events = (1..8).map { idx ->
            cal.set(2026, Calendar.AUGUST, idx, 21, 0, 0)
            PlaybackEventEntity(
                videoId = "yt_w_$idx",
                title = "Song $idx",
                artist = if (idx <= 3) "Top Artist" else "Artist $idx",
                album = "Album ${idx % 3}",
                startedAtMs = cal.timeInMillis,
                listenedMs = 180_000L,
                completed = true,
                userId = "yt_u1"
            )
        }
        val wrapped = AnalyticsEngine.buildWrappedReport(events, 2026)
        assertTrue(wrapped.hasEnoughData)
        assertEquals(8, wrapped.topSongs.size)
        assertEquals(12, wrapped.monthlyMinutes.size)
        assertEquals(8, wrapped.activeDays)
        assertTrue(wrapped.mostActiveDayLabel != "N/A")
        assertEquals(8, wrapped.newDiscoveriesCount)

        val recap = AnalyticsEngine.buildMonthlyRecap(events, 2026, Calendar.AUGUST)
        assertEquals(8, recap.totalPlays)
        assertTrue(recap.topAlbums.isNotEmpty())
        val recapBmp = ReceiptBitmapExporter.renderMonthlyRecapBitmap(recap, "Gaurav")
        assertTrue(recapBmp.width > 500 && recapBmp.height > 500)
        val slideBmp = ReceiptBitmapExporter.renderWrappedCardBitmap(wrapped, "Gaurav", slideIndex = 2)
        assertTrue(slideBmp.width > 500 && slideBmp.height > 500)
    }

    @Test
    fun `phase 6 personalized autoplay ranks artist and user history affinity while deduplicating queue`() = runBlocking {
        val radioMap = mapOf(
            "Seed1111111" to listOf(
                YtTrack(id = "yt_Generic9999", title = "Unrelated Song", artist = "Random Singer", durationSeconds = 180),
                YtTrack(id = "yt_FavArtist22", title = "Favorite Followup", artist = "Prateek Kuhad", durationSeconds = 210),
                YtTrack(id = "yt_Queued33333", title = "Already Queued", artist = "Prateek Kuhad", durationSeconds = 200)
            )
        )
        val service = fakeYtService(radioTracks = radioMap)
        val repo = MusicRepository(db.musicDao(), ytMusicService = service)
        repo.setCurrentUserId("yt_u1")
        val analyticsRepo = AnalyticsRepository(db.musicDao())
        analyticsRepo.recordListeningSession(
            userId = "yt_u1",
            track = Track(id = "yt_Past111111", title = "Cold/Mess", artist = "Prateek Kuhad", artwork = "", durationSeconds = 210),
            startedAtMs = System.currentTimeMillis() - 60_000L,
            listenedMs = 150_000L
        )

        val engine = PersonalizedAutoplayEngine(repo, analyticsRepo, service)
        val seed = Track(id = "yt_Seed1111111", title = "Kasoor", artist = "Prateek Kuhad", artwork = "", durationSeconds = 195)
        val next = engine.recommendNextTracks(seedTrack = seed, existingQueueIds = setOf("yt_Queued33333"))

        assertEquals(2, next.size)
        assertFalse(next.any { it.id == "yt_Queued33333" })
        assertEquals("yt_FavArtist22", next.first().id)
    }

    @Test
    fun `phase 7 together room code lookup normalizes codes, validates remotely, and handles expired or unknown rooms cleanly`() = runBlocking {
        assertEquals("FM-4821", TogetherInviteLinks.normalizeRoomCode("  fm-4821 "))
        assertEquals("FM-4821", TogetherInviteLinks.normalizeRoomCode("4821"))
        assertEquals("FM-4821", TogetherInviteLinks.parseLegacyInviteNotice("anyfy://together?code=FM-4821")?.hintCode)

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (req.url.encodedPath) {
                "/api/rooms/FM-4821" -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"success":true,"room":{"code":"FM-4821","name":"Late Night Vibes","hostName":"Maya","participantCount":3,"maxParticipants":20,"isLocked":false,"currentTrack":{"title":"Nights","artist":"Frank Ocean"}}}""".toResponseBody("application/json".toMediaType()))
                    .build()
                "/api/rooms/EXP410" -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(410).message("Gone")
                    .body("""{"success":false,"errorCode":"ROOM_EXPIRED","error":"This room has expired or ended."}""".toResponseBody("application/json".toMediaType()))
                    .build()
                else -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                    .body("""{"success":false,"errorCode":"ROOM_NOT_FOUND","error":"Room not found or has ended."}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
        }.build()

        val found = TogetherInviteLinks.fetchRoomPreview("FM-4821", listOf("https://flinsmusicbackend.onrender.com"), client)
        assertTrue(found.isSuccess)
        assertEquals("Late Night Vibes", found.getOrThrow().name)
        assertEquals("Maya", found.getOrThrow().hostName)
        assertTrue(found.getOrThrow().isVerifiedRemote)

        val expired = TogetherInviteLinks.fetchRoomPreview("EXP410", listOf("https://flinsmusicbackend.onrender.com"), client)
        assertTrue(expired.isFailure)
        assertTrue(expired.exceptionOrNull()?.message?.contains("expired", ignoreCase = true) == true)

        val missing = TogetherInviteLinks.fetchRoomPreview("BAD999", listOf("https://flinsmusicbackend.onrender.com"), client)
        assertTrue(missing.isFailure)
    }

    @Test
    fun `phase 8 firearena2 admin verification enforces credential check and rejects spoofing`() {
        assertTrue(AdminDashboardViewModel.isUserAdmin("firearena2"))
        assertTrue(AdminDashboardViewModel.isUserAdmin("@firearena2"))
        assertTrue(AdminDashboardViewModel.isUserAdmin("admin@flinsmusic.com"))
        assertFalse(AdminDashboardViewModel.isUserAdmin("normaluser"))

        val verifiedHandleAdmin = YtAccount(
            id = "UCverified123",
            name = "Fire Arena",
            email = "@firearena2",
            cookie = "SAPISID=abc123; SID=xyz"
        )
        assertTrue(AdminDashboardViewModel.isAccountAdmin(verifiedHandleAdmin))

        val spoofedDisplayName = YtAccount(
            id = "UCother999",
            name = "firearena2",
            email = "@notadmin",
            cookie = "SAPISID=abc123"
        )
        assertFalse("Display name spoofing must never grant admin access", AdminDashboardViewModel.isAccountAdmin(spoofedDisplayName))

        val unauthenticatedAdmin = YtAccount(
            id = "firearena2",
            name = "firearena2",
            email = "firearena2",
            cookie = ""
        )
        assertFalse("Username/ID without active cookie must never grant admin access", AdminDashboardViewModel.isAccountAdmin(unauthenticatedAdmin))
    }
}
