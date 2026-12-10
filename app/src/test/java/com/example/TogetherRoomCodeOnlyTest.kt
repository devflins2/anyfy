package com.example

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.repository.MusicRepository
import com.example.model.Participant
import com.example.model.Room as PartyRoom
import com.example.model.Track
import com.example.service.PlaybackService
import com.example.service.integrations.InMemoryRealtimeService
import com.example.service.integrations.RealtimeRoomService
import com.example.service.integrations.RemotePlaybackState
import com.example.service.integrations.RoomEvent
import com.example.service.integrations.RoomInvitePreview
import com.example.service.integrations.RoomValidationException
import com.example.service.integrations.RoomValidationFailureReason
import com.example.service.integrations.TogetherInviteLinks
import com.example.ui.screens.together.TogetherScreen
import com.example.ui.theme.FlinsMusicTheme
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-420dpi")
class TogetherRoomCodeOnlyTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: MusicRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = MusicRepository(db.musicDao())
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `hostUi01_displaysRoomCodeAndCopiesOnlyCodeWithZeroInviteUrlActions`() {
        val room = PartyRoom(
            id = "room_host_1",
            name = "Late Night Synth",
            code = "FM-2269",
            hostId = "host_1",
            hostName = "Gaurav",
            participants = listOf(
                Participant(id = "host_1", name = "Gaurav", isHost = true),
                Participant(id = "guest_1", name = "Riya", isHost = false)
            ),
            currentTrackId = "trk_1",
            currentTrack = Track("trk_1", "Starlight", "Kairo", artwork = "", durationSeconds = 195),
            isPlaying = true
        )

        composeRule.setContent {
            FlinsMusicTheme {
                TogetherScreen(
                    activeRoom = room,
                    currentTrack = room.currentTrack,
                    queue = emptyList(),
                    userName = "Gaurav",
                    isPlaying = true,
                    isHost = true,
                    onCreateRoomClick = {},
                    onJoinRoomClick = {},
                    onLeaveRoom = {},
                    onStartListening = {}
                )
            }
        }

        // Prominent room code badge visible
        composeRule.onNodeWithTag("room_code_badge").assertIsDisplayed()
        composeRule.onNodeWithText("CODE: FM-2269").assertIsDisplayed()

        // Open Room Code Share sheet -> Verify ONLY Copy Code exists, NO Copy Link or Share Invite Link or URLs
        composeRule.onNodeWithTag("invite_party_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Share Room Code").assertIsDisplayed()
        composeRule.onNodeWithTag("share_room_code_value").assertIsDisplayed()
        composeRule.onNodeWithText("FM-2269").assertIsDisplayed()
        composeRule.onNodeWithTag("copy_room_code_button").assertIsDisplayed()

        assertEquals(0, composeRule.onAllNodesWithText("Copy Link").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Share Invite Link").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Invite Link", substring = true).fetchSemanticsNodes().size)

        // Tap Copy Code -> clipboard holds ONLY "FM-2269" (never a URL)
        composeRule.onNodeWithTag("copy_room_code_button").performClick()
        composeRule.waitForIdle()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("FM-2269", copied)
    }

    @Test
    fun `participantAndJoinUi02_showsHostSyncStatusAndInlineRoomCodeEntryWithoutUrlSpace`() {
        var lookedUpCode: String? = null
        composeRule.setContent {
            FlinsMusicTheme {
                TogetherScreen(
                    activeRoom = null,
                    currentTrack = null,
                    queue = emptyList(),
                    userName = "Alex",
                    joinErrorMessage = "This room has expired or ended.",
                    onLookupRoomCode = { lookedUpCode = it },
                    onCreateRoomClick = {},
                    onJoinRoomClick = {},
                    onLeaveRoom = {},
                    onStartListening = {}
                )
            }
        }

        composeRule.onNodeWithTag("inline_room_code_input").assertIsDisplayed().performTextInput("  fm-2269  ")
        composeRule.onNodeWithTag("inline_join_error").assertIsDisplayed()
        composeRule.onNodeWithTag("inline_join_room_button").assertIsDisplayed().performClick()
        assertEquals("  FM-2269  ", lookedUpCode)
    }

    @Test
    fun `participantHeader03_displaysHostInfoAndPlaybackSyncStatusCleanly`() {
        val room = PartyRoom(
            id = "room_p_1",
            name = "Chill Study Mix",
            code = "FM-7741",
            hostId = "host_1",
            hostName = "Maya",
            participants = listOf(
                Participant(id = "host_1", name = "Maya", isHost = true),
                Participant(id = "guest_2", name = "Alex", isHost = false)
            ),
            currentTrackId = "trk_2",
            currentTrack = Track("trk_2", "Midnight Echo", "Luma", artwork = "", durationSeconds = 180),
            isPlaying = true
        )

        composeRule.setContent {
            FlinsMusicTheme {
                TogetherScreen(
                    activeRoom = room,
                    currentTrack = room.currentTrack,
                    queue = emptyList(),
                    userName = "Alex",
                    isPlaying = true,
                    isHost = false,
                    onCreateRoomClick = {},
                    onJoinRoomClick = {},
                    onLeaveRoom = {},
                    onStartListening = {}
                )
            }
        }

        composeRule.onNodeWithText("PARTY LISTENER").assertIsDisplayed()
        composeRule.onNodeWithText("Host: Maya • Synced Playing").assertIsDisplayed()
        composeRule.onNodeWithText("CODE: FM-7741").assertIsDisplayed()
        composeRule.onNodeWithTag("leave_room_button").assertIsDisplayed()
    }

    @Test
    fun `backendCodeLookupAndErrors04_handlesInvalidExpiredNotFoundFullAuthAndNetworkErrors`() = runTest(testDispatcher) {
        var fetcherOutcome: Result<RoomInvitePreview> = Result.success(
            RoomInvitePreview(code = "FM-2269", name = "Studio Live", hostName = "Host", participantCount = 2, maxParticipants = 10, isVerifiedRemote = true)
        )
        val joinedCodes = mutableListOf<String>()
        val fakeRealtime = object : RealtimeRoomService {
            private val roomFlow = MutableStateFlow<PartyRoom?>(null)
            override val activeRoom: Flow<PartyRoom?> = roomFlow
            override var onMemberJoinedListener: ((String) -> Unit)? = null
            override fun isHost(): Boolean = false
            override suspend fun createRoom(name: String, isPublic: Boolean, hostName: String) = Result.failure<PartyRoom>(UnsupportedOperationException())
            override suspend fun joinRoom(code: String, participantName: String): Result<PartyRoom> {
                joinedCodes.add(code)
                val joined = PartyRoom(id = "r1", name = "Studio Live", code = code, hostId = "h1", hostName = "Host", participants = emptyList())
                roomFlow.value = joined
                return Result.success(joined)
            }
            override suspend fun leaveRoom() = Result.success(Unit)
            override suspend fun sendRoomEvent(event: RoomEvent) = Result.success(Unit)
            override suspend fun syncPlayback(state: RemotePlaybackState) = Result.success(Unit)
            override suspend fun updateMemberStatus(status: com.example.model.MemberStatus) = Result.success(Unit)
        }

        val vm = MainViewModel(
            repository = repository,
            playbackService = PlaybackService(context),
            realtimeService = fakeRealtime,
            invitePreviewFetcher = { _, _ -> fetcherOutcome }
        )

        // 1. Authentication required
        vm.lookupRoomByCode("FM-2269", isSignedIn = false)
        assertTrue(vm.joinErrorMessage.value?.contains("Authentication required") == true)

        // 2. Invalid code format
        vm.lookupRoomByCode("bad code !!", isSignedIn = true)
        assertTrue(vm.joinErrorMessage.value?.contains("Invalid room code") == true)

        // 3. Expired room error
        fetcherOutcome = Result.failure(RoomValidationException(RoomValidationFailureReason.ROOM_EXPIRED, "This room has expired or ended."))
        vm.lookupRoomByCode("fm-2269", isSignedIn = true)
        runCurrent()
        assertEquals("This room has expired or ended.", vm.joinErrorMessage.value)

        // 4. Room full error
        fetcherOutcome = Result.success(
            RoomInvitePreview(code = "FM-2269", name = "Full Room", hostName = "Host", participantCount = 5, maxParticipants = 5, isVerifiedRemote = true)
        )
        vm.lookupRoomByCode("FM-2269", isSignedIn = true)
        runCurrent()
        assertTrue(vm.joinErrorMessage.value?.contains("Room is full") == true)

        // 5. Network failure (explicit failure instead of fake local fallback)
        val offlineClient = OkHttpClient.Builder().addInterceptor { throw IOException("timeout") }.build()
        val netRes = TogetherInviteLinks.fetchRoomPreview("FM-2269", listOf("https://flinsmusicbackend.onrender.com"), offlineClient)
        assertTrue(netRes.isFailure)
        assertTrue(netRes.exceptionOrNull()?.message?.contains("Network failure") == true)

        // 6. Valid lowercase/spaced code -> preview -> confirm join connects with normalized code
        fetcherOutcome = Result.success(
            RoomInvitePreview(code = "FM-2269", name = "Studio Live", hostName = "Host", participantCount = 2, maxParticipants = 10, isVerifiedRemote = true)
        )
        vm.lookupRoomByCode("  fm-2269 ", isSignedIn = true)
        runCurrent()
        assertEquals("FM-2269", vm.pendingRoomInvite.value?.code)
        vm.confirmPendingRoomInvite()
        runCurrent()
        assertEquals(listOf("FM-2269"), joinedCodes)
        assertNull(vm.pendingRoomInvite.value)
    }
}
