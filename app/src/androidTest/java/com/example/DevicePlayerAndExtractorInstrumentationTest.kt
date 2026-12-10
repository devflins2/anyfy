package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.size.Size
import com.example.model.Track
import com.example.service.PlaybackService
import com.example.service.PlayerStatus
import com.example.service.audio.AudioEffectsManager
import com.example.service.audio.AudioOutputRouteCategory
import com.example.service.integrations.StreamException
import com.example.service.integrations.YouTubeService
import com.example.ui.components.BackdropBlurTransformation
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class DevicePlayerAndExtractorInstrumentationTest {

    @Test
    fun deviceTest01_backdropBlurWorksOnRealDeviceAcrossApisIncludingApi27() = runBlocking {
        val input = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        input.eraseColor(Color.BLACK)
        for (x in 150 until 250) {
            for (y in 170 until 230) {
                input.setPixel(x, y, Color.rgb(255, 60, 40))
            }
        }

        val transform = BackdropBlurTransformation(targetMaxDim = 96, blurRadius = 14, saturation = 0.22f)
        val blurred = transform.transform(input, Size(96, 96))
        assertEquals(96, blurred.width)
        assertEquals(96, blurred.height)

        val centerPx = blurred.getPixel(48, 48)
        val r = Color.red(centerPx)
        val g = Color.green(centerPx)
        val b = Color.blue(centerPx)
        assertTrue(
            "API ${Build.VERSION.SDK_INT} must render smoothed monochrome backdrop (got R=$r G=$g B=$b)",
            abs(r - g) < 35 && r < 220
        )
        assertTrue("Blur energy must diffuse outward", Color.red(blurred.getPixel(30, 48)) > 0)
    }

    @Test
    fun deviceTest02_youtubeDlInitializesAndPlaybackServiceHandlesUnavailableCleanlyOnDevice() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        YoutubeDL.getInstance().init(context)

        val stubFailingYouTube = object : YouTubeService {
            override suspend fun resolveStreamUrl(videoId: String, forceRefresh: Boolean) =
                Result.failure<String>(
                    StreamException(
                        code = StreamException.VIDEO_UNAVAILABLE,
                        message = "Track unavailable on YouTube ($videoId): This video is unavailable",
                        isRecoverable = false
                    )
                )

            override suspend fun resolveTrackStream(track: Track, forceRefresh: Boolean) =
                resolveStreamUrl(track.id.removePrefix("yt_"), forceRefresh)

            override suspend fun searchTracks(query: String): List<Track> = emptyList()
        }

        val service = PlaybackService(context = null, youTubeService = stubFailingYouTube)
        val track = Track(
            id = "yt_RSalD6I6u2Q",
            title = "RUN",
            artist = "Vardan Blues",
            artwork = "",
            durationSeconds = 200
        )
        service.playTrack(track, listOf(track))
        delay(150L)

        val state = service.uiState.value
        assertEquals(PlayerStatus.UNAVAILABLE, state.status)
        assertFalse(state.isPlaying)
        assertEquals(0L, state.currentPositionMs)
        assertTrue(state.errorMessage?.contains("RSalD6I6u2Q") == true)
    }

    @Test
    fun deviceTest03_audioOutputDiscoveryAndSpeakerRoutingWorkOnHardware() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fxMgr = AudioEffectsManager.getInstance(context)
        val devices = fxMgr.refreshOutputDevices()
        assertTrue("Hardware must report at least Phone Speaker", devices.isNotEmpty())
        val speaker = devices.firstOrNull { it.routeCategory == AudioOutputRouteCategory.PHONE_SPEAKER }
        assertTrue("Expected Phone Speaker device entry", speaker != null)
        assertEquals(Build.MODEL, speaker!!.typeLabel)
        assertEquals(1, devices.count { it.routeCategory == AudioOutputRouteCategory.PHONE_SPEAKER })
        // Ensure Phone Speaker AudioDeviceInfo resolves cleanly via real Android AudioManager
        val resolvedInfo = fxMgr.resolveAudioDeviceInfo(speaker)
        assertTrue("Expected non-null AudioDeviceInfo for Phone Speaker", resolvedInfo != null)
        val realService = PlaybackService(context = context)
        assertTrue(realService.selectAudioOutputDevice(speaker))
        assertTrue(fxMgr.refreshOutputDevices().first { it.id == speaker.id }.isActive)
        realService.release()
    }
}
