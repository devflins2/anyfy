package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.Track
import com.example.service.PlaybackService
import com.example.service.integrations.LiveYouTubeService
import com.example.service.integrations.NetworkResilientDns
import com.example.service.integrations.YouTubeService
import com.example.service.integrations.YouTubeStreamHeaders
import com.example.service.simpmusic.extractor.ResolvedStreamCandidate
import com.example.service.simpmusic.extractor.SimpMusicExtractor
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CellularNetworkStreamingResilienceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `dualStackDns01_ordersIpv4BeforeIpv6OnDualStackAndPreservesIpv6Only`() {
        val v6a = InetAddress.getByName("2405:201:1::1") as Inet6Address
        val v6b = InetAddress.getByName("2404:6800:4007:800::200e") as Inet6Address
        val v4a = InetAddress.getByName("142.250.193.14") as Inet4Address
        val v4b = InetAddress.getByName("172.217.166.14") as Inet4Address

        // Dual-stack response with IPv6 first (typical Jio cellular response) -> IPv4 ordered first, IPv6 retained
        val ordered = NetworkResilientDns.orderDualStackAddresses(listOf(v6a, v6b, v4a, v4b))
        assertEquals(listOf(v4a, v4b, v6a, v6b), ordered)

        // IPv6-only response -> preserved intact without dropping any address
        val v6Only = NetworkResilientDns.orderDualStackAddresses(listOf(v6a, v6b))
        assertEquals(listOf(v6a, v6b), v6Only)
    }

    @Test
    fun `networkChange02_evictsStaleCachedStreamUrlsAndQueuedGooglevideoUrls`() = runBlocking {
        val ytService = LiveYouTubeService()
        ytService.setContext(context)

        val currentTrack = Track(
            id = "yt_dQw4w9WgXcQ",
            title = "Current Track",
            artist = "Artist",
            artwork = "",
            durationSeconds = 200,
            audioUrl = "https://rr1---sn-cvh7knzl.googlevideo.com/videoplayback?expire=4102444800&ip=10.1.1.1"
        )
        val nextTrack = Track(
            id = "yt_9bZkp7q19f0",
            title = "Next Track",
            artist = "Artist 2",
            artwork = "",
            durationSeconds = 210,
            audioUrl = "https://rr2---sn-cvh7knzl.googlevideo.com/videoplayback?expire=4102444800&ip=10.1.1.1"
        )

        // Populate stream cache via resolveTrackStream on direct non-expired URL
        val resolved = ytService.resolveTrackStream(currentTrack)
        assertTrue(resolved.isSuccess)

        val playbackService = PlaybackService(context = null, youTubeService = ytService)
        playbackService.playTrack(currentTrack, listOf(currentTrack, nextTrack))

        // Simulate switching from Wi-Fi/Airtel to Jio mobile data
        playbackService.onActiveNetworkChanged()

        // Next unplayed googlevideo track must have its IP-bound preloaded audioUrl cleared so it re-resolves on new IP
        val updatedQueue = playbackService.uiState.value.queue
        assertEquals(2, updatedQueue.size)
        assertNull(updatedQueue[1].audioUrl)
        // Queue order and track identity preserved
        assertEquals("yt_9bZkp7q19f0", updatedQueue[1].id)
    }

    @Test
    fun `headersAndRange03_neverInjectsStaticRangeHeaderAndMatchesClientUserAgent`() {
        val androidUrl = "https://rr3---sn-h557snl7.googlevideo.com/videoplayback?itag=251&c=ANDROID_VR&expire=4102444800"
        val headers = YouTubeStreamHeaders.buildRequestHeadersForUrl(androidUrl)

        assertFalse("Must never set static Range header", headers.containsKey("Range"))
        assertEquals("identity", headers["Accept-Encoding"])
        assertEquals(YouTubeStreamHeaders.USER_AGENT_ANDROID_VR, headers["User-Agent"])
    }

    @Test
    fun `onDeviceExtractor04_parsesYtDlpAudioFormatsWithoutOffDeviceFallback`() {
        val sampleJson = """
            {
              "id": "RSalD6I6u2Q",
              "formats": [
                {"format_id": "137", "url": "https://rr1.googlevideo.com/v?itag=137", "vcodec": "avc1", "acodec": "none", "ext": "mp4"},
                {"format_id": "140", "url": "https://rr1.googlevideo.com/a?itag=140&expire=4102444800", "vcodec": "none", "acodec": "mp4a.40.2", "ext": "m4a", "abr": 128.0},
                {"format_id": "251", "url": "https://rr1.googlevideo.com/a?itag=251&expire=4102444800", "vcodec": "none", "acodec": "opus", "ext": "webm", "abr": 160.0}
              ]
            }
        """.trimIndent()

        val parsed = SimpMusicExtractor.parseYtDlpJsonOutput(sampleJson)
        assertEquals(2, parsed.size)
        assertTrue(parsed.none { it.itag == 137 })
        assertTrue(parsed.any { it.itag == 140 && it.mimeType == "audio/mp4" })
        assertTrue(parsed.any { it.itag == 251 && it.mimeType == "audio/webm" })
    }
}
