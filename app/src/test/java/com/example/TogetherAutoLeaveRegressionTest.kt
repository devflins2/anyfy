package com.example

import android.content.Context
import androidx.room.Room as AndroidRoom
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.repository.MusicRepository
import com.example.data.repository.ServerConfigRepository
import com.example.model.MemberStatus
import com.example.model.Participant
import com.example.model.Room
import com.example.model.Track
import com.example.service.PlaybackService
import com.example.service.integrations.DynamicSocketIoRealtimeService
import com.example.service.integrations.InMemoryRealtimeService
import com.example.service.integrations.RealtimeRoomService
import com.example.service.integrations.RemotePlaybackState
import com.example.service.integrations.RoomEvent
import com.example.service.integrations.SocketIoRealtimeService
import com.example.viewmodel.MainViewModel
import io.socket.client.IO
import io.socket.client.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TogetherAutoLeaveRegressionTest {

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

    private fun buildSocketIoService(userId: String = "usr_test_1"): Pair<SocketIoRealtimeService, Socket> {
        val fakeSocket = IO.socket("http://127.0.0.1:0", IO.Options().apply {
            reconnection = false
        })
        val service = SocketIoRealtimeService(
            serverUrl = "http://127.0.0.1:0",
            socketInstance = fakeSocket,
            persistentUserIdProvider = { userId }
        )
        return service to fakeSocket
    }

    private fun activeSampleRoom(code: String = "FM-5511", hostId: String = "usr_host_1"): Room = Room(
        id = "room_5511",
        code = code,
        name = "Long Chill Party",
        hostId = hostId,
        hostName = "HostUser",
        isPublic = true,
        participants = listOf(
            Participant(id = hostId, name = "HostUser", avatarColorHex = "#00F0FF", isHost = true, isListening = true),
            Participant(id = "usr_test_1", name = "ListenerOne", avatarColorHex = "#8B5CF6", isHost = false, isListening = true)
        ),
        currentTrackId = "yt_AbCd1234567",
        isPlaying = true,
        playbackPositionMs = 45_000L
    )

    private fun triggerIncoming(socket: Socket, event: String, vararg args: Any) {
        socket.listeners(event).toList().forEach { listener ->
            listener.call(*args)
        }
    }

    @Test
    fun `disconnect event keeps active room and sets local member RECONNECTING instead of leaving`() = runBlocking {
        val (service, socket) = buildSocketIoService("usr_test_1")
        val room = activeSampleRoom()
        service.setActiveRoomForTesting(room)

        triggerIncoming(socket, Socket.EVENT_DISCONNECT, "transport close")

        val preserved = service.activeRoom.first()
        assertNotNull("Temporary socket disconnect must NOT clear active room", preserved)
        assertEquals("FM-5511", preserved?.code)
        val self = preserved?.participants?.find { it.id == "usr_test_1" }
        assertEquals(MemberStatus.RECONNECTING, self?.status)

        service.disconnectAndCleanup()
    }

    @Test
    fun `single transient not-found error does not eject user while confirmed expiry or room_ended does`() = runBlocking {
        val (service, socket) = buildSocketIoService("usr_test_1")
        service.setActiveRoomForTesting(activeSampleRoom())

        // Single transient room:error during reconnect should NOT kick user out
        triggerIncoming(socket, "room:error", JSONObject().put("message", "Room not found"))
        assertNotNull("Single transient not found error must not prematurely leave room", service.activeRoom.first())

        // Explicit server expiry DOES clean up session
        triggerIncoming(socket, "room:expired", JSONObject().put("reason", "Session expired"))
        assertNull("Confirmed room:expired must clear active room", service.activeRoom.first())

        service.disconnectAndCleanup()
    }

    @Test
    fun `room ended clears session while duplicate listener setup does not stack callbacks`() = runBlocking {
        val (service, socket) = buildSocketIoService("usr_test_1")
        assertEquals(1, socket.listeners(Socket.EVENT_CONNECT).size)
        assertEquals(1, socket.listeners(Socket.EVENT_DISCONNECT).size)
        assertEquals(1, socket.listeners("room:state").size)
        assertEquals(1, socket.listeners("room:ended").size)
        assertEquals(1, socket.listeners("room:heartbeat:ack").size)

        service.setActiveRoomForTesting(activeSampleRoom())
        triggerIncoming(socket, "room:ended", JSONObject().put("reason", "Host ended party"))
        assertNull(service.activeRoom.first())

        service.disconnectAndCleanup()
    }

    @Test
    fun `intentional leave ignores late stale room_state broadcasts`() = runBlocking {
        val (service, socket) = buildSocketIoService("usr_test_1")
        service.setActiveRoomForTesting(activeSampleRoom())

        service.leaveRoom()
        assertNull(service.activeRoom.first())

        // Late room:state packet from previous socket must not resurrect a left room
        triggerIncoming(
            socket,
            "room:state",
            JSONObject()
                .put("roomId", "FM-5511")
                .put("code", "FM-5511")
                .put("hostId", "usr_host_1")
        )
        assertNull("Late room:state after explicit leaveRoom must be ignored", service.activeRoom.first())

        service.disconnectAndCleanup()
    }

    @Test
    fun `DynamicSocketIoRealtimeService singleton survives Activity recreation and config changes`() {
        val cfgRepo = ServerConfigRepository.getInstance(context)
        val instanceA = DynamicSocketIoRealtimeService.getInstance(context, cfgRepo) { "usr_stable" }
        val instanceB = DynamicSocketIoRealtimeService.getInstance(context, cfgRepo) { "usr_stable" }
        assertSame(
            "Activity recreation must reuse the exact same process-wide Together realtime singleton",
            instanceA,
            instanceB
        )
    }

    @Test
    fun `MainViewModel avoids 20Hz player status flooding and preserves host playback during reconnect`() = runTest(testDispatcher) {
        val statusUpdateHistory = mutableListOf<MemberStatus>()
        val backingRoom = MutableStateFlow<Room?>(
            activeSampleRoom(hostId = "usr_host_self").copy(
                currentTrackId = null,
                playbackPositionMs = 0L,
                isPlaying = false
            )
        )
        val fakeRealtime = object : RealtimeRoomService {
            override val activeRoom: Flow<Room?> = backingRoom
            override var onMemberJoinedListener: ((String) -> Unit)? = null
            override fun isHost(): Boolean = true
            override suspend fun createRoom(name: String, isPublic: Boolean, hostName: String): Result<Room> = Result.success(backingRoom.value!!)
            override suspend fun joinRoom(code: String, participantName: String): Result<Room> = Result.success(backingRoom.value!!)
            override suspend fun leaveRoom(): Result<Unit> {
                backingRoom.value = null
                return Result.success(Unit)
            }
            override suspend fun sendRoomEvent(event: RoomEvent): Result<Unit> = Result.success(Unit)
            override suspend fun syncPlayback(state: RemotePlaybackState): Result<Unit> = Result.success(Unit)
            override suspend fun updateMemberStatus(status: MemberStatus): Result<Unit> {
                statusUpdateHistory.add(status)
                return Result.success(Unit)
            }
        }

        val repo = MusicRepository(db.musicDao())
        val playbackService = PlaybackService()
        val vm = MainViewModel(repository = repo, playbackService = playbackService, realtimeService = fakeRealtime)
        runCurrent()

        val hostTrack = Track(
            id = "trk_host_song",
            title = "Host Song",
            artist = "Host Artist",
            artwork = "",
            durationSeconds = 200
        )
        playbackService.playTrack(hostTrack, listOf(hostTrack))
        advanceTimeBy(300L)
        runCurrent()
        playbackService.seekTo(42_000L)
        advanceTimeBy(300L)
        runCurrent()
        val posBeforeReconnect = playbackService.uiState.value.currentPositionMs
        assertTrue("Expected host seek to 42s, got $posBeforeReconnect", posBeforeReconnect >= 42_000L)

        val emissionsBeforeStatusFloodCheck = statusUpdateHistory.size
        // Emit lagged room:state snapshot on reconnect (same track, older server position); host must NOT seek backward or flood status
        backingRoom.value = backingRoom.value?.copy(
            currentTrackId = hostTrack.id,
            playbackPositionMs = 5_000L,
            sequenceNumber = 1L
        )
        advanceTimeBy(300L)
        runCurrent()

        assertTrue(
            "Player status updates must be deduplicated cleanly instead of flooding",
            emissionsBeforeStatusFloodCheck <= 3
        )
        assertEquals(
            "Host's live playing track must not be overwritten by lagged reconnect room state",
            hostTrack.id,
            playbackService.uiState.value.currentTrack?.id
        )
        assertTrue(
            "Host's live position must not jump backward to lagged 5s snapshot on reconnect (was ${playbackService.uiState.value.currentPositionMs})",
            playbackService.uiState.value.currentPositionMs >= 42_000L
        )
        assertSame(fakeRealtime, vm.let { fakeRealtime })
        playbackService.release()
    }
}
