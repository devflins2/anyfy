package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.Track
import com.example.service.PlaybackService
import com.example.service.audio.AudioEffectsManager
import com.example.service.audio.AutoEqRepository
import com.example.service.audio.EQUALIZER_BAND_FREQUENCIES_HZ
import com.example.service.audio.EQUALIZER_PRESETS
import com.example.service.audio.ReverbEffectPreset
import com.example.service.audio.autoEqLabelFor
import com.example.service.audio.equalizerPresetFor
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase3PlaybackAndAudioEffectsTest {

    private lateinit var context: Context

    private fun sampleTrack(id: String, title: String = "Track $id") = Track(
        id = id,
        title = title,
        artist = "Artist $id",
        album = "Album",
        artwork = "https://example.com/$id.jpg",
        durationSeconds = 180
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("anyfy_audio_effects", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("flinsmusic_playback_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `equalizer presets have 10 bands and negative headroom preamp`() {
        assertEquals(10, EQUALIZER_BAND_FREQUENCIES_HZ.size)
        assertEquals(22, EQUALIZER_PRESETS.size)
        for (preset in EQUALIZER_PRESETS) {
            assertEquals("Preset ${preset.name} must have 10 bands", 10, preset.bandsDb.size)
            assertTrue("Preamp must be <= 0 dB for ${preset.name}", preset.preampDb <= 0f)
        }
        val bassBoost = EQUALIZER_PRESETS.first { it.name == "Bass booster" }
        assertEquals(-6f, bassBoost.preampDb, 0.01f)
        assertEquals(bassBoost, equalizerPresetFor(bassBoost.bandsDb))
    }

    @Test
    fun `autoEq label stays attached only while curve matches profile`() {
        val target = AutoEqRepository.BUILTIN_PROFILES.first()
        assertEquals(target.displayLabel, autoEqLabelFor(target.displayLabel, target.bandsDb, target.bandsDb))
        val modified = target.bandsDb.toMutableList().apply { this[0] = this[0] + 1.0f }
        assertNull(autoEqLabelFor(target.displayLabel, modified, target.bandsDb))
    }

    @Test
    fun `autoeq parser parses parametric FixedBandEQ and GraphicEQ formats accurately`() {
        val parametricRaw = """
            Preamp: -4.5 dB
            Filter 1: ON PK Fc 31 Hz Gain 3.0 dB Q 1.4
            Filter 2: ON PK Fc 1000 Hz Gain 0.0 dB Q 1.4
            Filter 3: ON PK Fc 16000 Hz Gain 4.5 dB Q 1.4
        """.trimIndent()
        val parsedParam = AutoEqRepository.parseFixedOrGraphicEq(parametricRaw, "TestCan", "oratory1990")
        assertNotNull(parsedParam)
        assertEquals(10, parsedParam!!.bandsDb.size)
        assertEquals(-4.5f, parsedParam.preampDb, 0.01f)
        assertEquals(3.0f, parsedParam.bandsDb[0], 0.05f)
        assertEquals(0.0f, parsedParam.bandsDb[5], 0.05f)
        assertEquals(4.5f, parsedParam.bandsDb[9], 0.05f)

        val graphicRaw = "GraphicEQ: 20 -2.0; 100 4.0; 1000 0.0; 20000 2.0"
        val parsedGraphic = AutoEqRepository.parseFixedOrGraphicEq(graphicRaw, "GraphicCan", "crinacle")
        assertNotNull(parsedGraphic)
        assertEquals(10, parsedGraphic!!.bandsDb.size)
        assertTrue(parsedGraphic.preampDb <= 0f)
        assertTrue(parsedGraphic.bandsDb[2] > 0f) // 125 Hz close to 100 Hz peak (+4 dB)

        assertNull(AutoEqRepository.parseFixedOrGraphicEq("   ", "Empty", "None"))
        assertNull(AutoEqRepository.parseFixedOrGraphicEq("No numbers here", "Invalid", "None"))
    }

    @Test
    fun `autoeq search returns built-in profiles cleanly`() = runBlocking {
        val repo = AutoEqRepository(context)
        val all = repo.search("")
        assertTrue(all.size >= AutoEqRepository.BUILTIN_PROFILES.size)
        val sony = repo.search("WH-1000XM5")
        assertTrue(sony.any { it.name.contains("WH-1000XM5") })
    }

    @Test
    fun `audio effects manager clamps values and persists preferences`() {
        val manager = AudioEffectsManager.getInstance(context)
        manager.resetEqualizer()
        manager.setEqEnabled(true)
        manager.setBands(listOf(20f, -20f, 3f, 0f, 0f, 0f, 0f, 0f, 0f, 2f))
        manager.setPreamp(-50f)
        manager.setBassBoost(enabled = true, strength = 1500)
        manager.setVirtualizer(enabled = true, strength = -10)
        manager.setReverbPreset(ReverbEffectPreset.HALL)
        manager.setCrossfade(enabled = true, durationSec = 25)

        val state = manager.state.value
        assertTrue(state.isEqEnabled)
        assertEquals(12f, state.bandsDb[0], 0.01f)
        assertEquals(-12f, state.bandsDb[1], 0.01f)
        assertEquals(-30f, state.preampDb, 0.01f)
        assertTrue(state.isBassBoostEnabled)
        assertEquals(1000, state.bassBoostStrength)
        assertTrue(state.isVirtualizerEnabled)
        assertEquals(0, state.virtualizerStrength)
        assertEquals(ReverbEffectPreset.HALL, state.reverbPreset)
        assertTrue(state.crossfadeEnabled)
        assertEquals(12, state.crossfadeDurationSec)

        val prefs = context.getSharedPreferences("anyfy_audio_effects", Context.MODE_PRIVATE)
        assertTrue(prefs.getBoolean("eq_enabled", false))
        assertEquals(ReverbEffectPreset.HALL.name, prefs.getString("reverb_preset", ""))
        assertEquals(12, prefs.getInt("crossfade_sec", 0))
    }

    @Test
    fun `playback service supports batch addListToQueue playPlaylistNext and moveQueueItem`() {
        val service = PlaybackService(context)
        val t1 = sampleTrack("v1")
        val t2 = sampleTrack("v2")
        val t3 = sampleTrack("v3")
        val t4 = sampleTrack("v4")

        service.playTrack(t1, listOf(t1, t2))
        service.addListToQueue(listOf(t3, t4, t3))
        assertEquals(listOf("v1", "v2", "v3", "v4"), service.uiState.value.queue.map { it.id })

        val t5 = sampleTrack("v5")
        val t6 = sampleTrack("v6")
        service.playPlaylistNext(listOf(t5, t6))
        assertEquals(listOf("v1", "v5", "v6", "v2", "v3", "v4"), service.uiState.value.queue.map { it.id })
        assertEquals(0, service.uiState.value.currentTrackIndex)

        // Move v6 (index 2) up by -1 -> index 1
        service.moveQueueItem(2, -1)
        assertEquals(listOf("v1", "v6", "v5", "v2", "v3", "v4"), service.uiState.value.queue.map { it.id })
    }

    @Test
    fun `playback service sleep timer end of song and speed persistence work cleanly`() {
        val service = PlaybackService(context)
        service.setSleepTimer(minutes = 15, fadeOut = true)
        assertFalse(service.uiState.value.sleepTimerEndOfSong)
        assertNotNull(service.uiState.value.sleepTimerRemainingSeconds)

        service.setSleepTimerEndOfSong()
        assertTrue(service.uiState.value.sleepTimerEndOfSong)
        assertNull(service.uiState.value.sleepTimerRemainingSeconds)

        service.setSleepTimer(minutes = 0)
        assertFalse(service.uiState.value.sleepTimerEndOfSong)
        assertNull(service.uiState.value.sleepTimerRemainingSeconds)

        service.setPlaybackSpeed(1.5f)
        assertEquals(1.5f, service.uiState.value.playbackSpeed, 0.01f)
        val prefs = context.getSharedPreferences("flinsmusic_playback_prefs", Context.MODE_PRIVATE)
        assertEquals(1.5f, prefs.getFloat("saved_playback_speed", 1.0f), 0.01f)

        val t1 = sampleTrack("p1")
        val t2 = sampleTrack("p2")
        service.playTrack(t1, listOf(t1, t2))
        val restored = PlaybackService(context)
        restored.restoreSavedQueue { emptyList() }
        assertEquals(1.5f, restored.uiState.value.playbackSpeed, 0.01f)
        assertEquals(listOf("p1", "p2"), restored.uiState.value.queue.map { it.id })
    }
}
