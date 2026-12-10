package com.example

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import coil.size.Size
import com.example.model.Track
import com.example.model.VisualQuality
import com.example.service.PlayerStatus
import com.example.ui.components.BackdropBlurTransformation
import com.example.ui.screens.player.FullPlayerScreen
import com.example.ui.theme.FlinsMusicTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-420dpi")
class PlayerBackgroundAndBackdropTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val trackWithArt = Track(
        id = "yt_dQw4w9WgXcQ",
        title = "Never Gonna Give You Up",
        artist = "Rick Astley",
        album = "Whenever You Need Somebody",
        artwork = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
        bannerArtwork = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
        durationSeconds = 213
    )

    private val trackNoArt = Track(
        id = "local_missing_art",
        title = "Ambient Test",
        artist = "Test Artist",
        album = "Unknown",
        artwork = "",
        bannerArtwork = "",
        durationSeconds = 180
    )

    @Test
    fun `test01_backdropBlurTransformation_downsamplesBlursAndPreservesAspectRatio`() = runBlocking {
        // High-contrast 400x400 bitmap with a bright white stripe in the center (simulating cover text)
        val input = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        input.eraseColor(Color.BLACK)
        for (x in 160 until 240) {
            for (y in 180 until 220) {
                input.setPixel(x, y, Color.rgb(255, 40, 40))
            }
        }

        val transformHigh = BackdropBlurTransformation(targetMaxDim = 120, blurRadius = 18, saturation = 0.2f)
        val transformBattery = BackdropBlurTransformation(targetMaxDim = 64, blurRadius = 6, saturation = 0.2f)
        assertNotEquals(transformHigh.cacheKey, transformBattery.cacheKey)

        val blurred = transformHigh.transform(input, Size(120, 120))
        assertEquals(120, blurred.width)
        assertEquals(120, blurred.height)

        // Bright center stripe must be strongly diffused and desaturated into muted monochrome grey
        val centerPx = blurred.getPixel(60, 60)
        val r = Color.red(centerPx)
        val g = Color.green(centerPx)
        val b = Color.blue(centerPx)
        assertTrue("Expected blurred monochrome toning (got R=$r G=$g B=$b)", kotlin.math.abs(r - g) < 35 && r < 200)
        assertTrue("Expected energy diffused into neighboring pixels", Color.red(blurred.getPixel(40, 60)) > 0)
    }

    @Test
    fun `test02_fullPlayerScreen_rendersBlurredBackdropSharpArtworkAndReadableControlsAcrossQualities`() {
        val currentTrackState = mutableStateOf(trackWithArt)
        val qualityState = mutableStateOf(VisualQuality.HIGH)
        var clickedNext = false

        composeRule.setContent {
            FlinsMusicTheme {
                FullPlayerScreen(
                    track = currentTrackState.value,
                    isPlaying = true,
                    playerStatus = PlayerStatus.PLAYING,
                    currentPositionMs = 30_000L,
                    durationMs = 213_000L,
                    isShuffle = false,
                    isRepeat = false,
                    isLiked = false,
                    bassPulse = 0.4f,
                    beatDeformation = 0.2f,
                    energyLevel = 0.6f,
                    visualQuality = qualityState.value,
                    isLyricsMode = false,
                    onToggleLyricsMode = {},
                    onTogglePlayPause = {},
                    onSeekTo = {},
                    onNext = { clickedNext = true },
                    onPrevious = {},
                    onToggleShuffle = {},
                    onToggleRepeat = {},
                    onToggleLike = {},
                    onOpenQueue = {},
                    onOpenTrackOptions = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithTag("player_blurred_backdrop").assertIsDisplayed()
        composeRule.onNodeWithTag("player_center_artwork").assertIsDisplayed()
        composeRule.onNodeWithText("Never Gonna Give You Up").assertIsDisplayed()
        composeRule.onNodeWithText("Rick Astley").assertIsDisplayed()
        composeRule.onNodeWithTag("player_progress_slider").assertIsDisplayed()
        composeRule.onNodeWithText("Lyrics").assertIsDisplayed()
        composeRule.onNodeWithText("Queue").assertIsDisplayed()

        // Transition song to missing-artwork track and switch to Battery Saver
        composeRule.runOnUiThread {
            qualityState.value = VisualQuality.BATTERY_SAVER
            currentTrackState.value = trackNoArt
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player_blurred_backdrop").assertIsDisplayed()
        composeRule.onNodeWithText("Ambient Test").assertIsDisplayed()

        // Ensure controls stay interactive over backdrop
        composeRule.onNodeWithContentDescription("Next Track").performClick()
        assertTrue(clickedNext)
    }

    @Test
    fun `test03_errorAndUnavailablePlayerState_displaysRetryAndPreservesMetadata`() {
        var retried = false
        composeRule.setContent {
            FlinsMusicTheme {
                FullPlayerScreen(
                    track = Track(
                        id = "yt_RSalD6I6u2Q",
                        title = "RUN",
                        artist = "Vardan Blues",
                        album = "Single",
                        artwork = "https://i.ytimg.com/vi/RSalD6I6u2Q/hqdefault.jpg",
                        durationSeconds = 200
                    ),
                    isPlaying = false,
                    playerStatus = PlayerStatus.UNAVAILABLE,
                    errorMessage = "Track unavailable on YouTube (RSalD6I6u2Q): This video is unavailable",
                    currentPositionMs = 0L,
                    durationMs = 200_000L,
                    isShuffle = false,
                    isRepeat = false,
                    isLiked = false,
                    bassPulse = 0.1f,
                    beatDeformation = 0.05f,
                    energyLevel = 0.1f,
                    visualQuality = VisualQuality.BALANCED,
                    isLyricsMode = false,
                    onToggleLyricsMode = {},
                    onTogglePlayPause = {},
                    onRetry = { retried = true },
                    onSeekTo = {},
                    onNext = {},
                    onPrevious = {},
                    onToggleShuffle = {},
                    onToggleRepeat = {},
                    onToggleLike = {},
                    onOpenQueue = {},
                    onOpenTrackOptions = {},
                    onClose = {}
                )
            }
        }

        composeRule.onNodeWithText("RUN").assertIsDisplayed()
        composeRule.onNodeWithText("Vardan Blues").assertIsDisplayed()
        composeRule.onNodeWithText("Track unavailable on YouTube (RSalD6I6u2Q): This video is unavailable")
            .assertIsDisplayed()
            .performClick()
        assertTrue(retried)
    }
}
