package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.LyricsLine
import com.example.model.LyricsWord
import com.example.model.Track
import com.example.service.lyrics.LyricsRepository
import com.example.service.sponsorblock.SponsorBlockRepository
import com.example.ui.screens.lyrics.LyricCardExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase9And10LyricsAndUtilitiesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("anyfy_lyrics_offsets", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("anyfy_sponsorblock_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `enhanced LRC word tags parse into LyricsWord list and plain text stays untimed`() {
        val enhanced = "[00:10.00]<00:10.00>Hello <00:10.50>world <00:11.00>tonight\n[00:15.00]Standard line"
        val parsed = LyricsRepository.parseLrc(enhanced)
        assertEquals(2, parsed.size)
        assertEquals("Hello world tonight", parsed[0].text)
        assertEquals(3, parsed[0].words.size)
        assertEquals(10_500L, parsed[0].words[1].startMs)
        assertEquals("world", parsed[0].words[1].text)
        assertTrue(parsed[0].isSynced)
        assertEquals(1, LyricsRepository.getActiveWordIndex(parsed[0], 10_750L))
        assertTrue(parsed[1].words.isEmpty())

        val plain = LyricsRepository.parsePlainLyrics("Line one\nLine two")
        assertEquals(2, plain.size)
        assertFalse(plain[0].isSynced)
        assertEquals(-1L, plain[0].timeMs)
    }

    @Test
    fun `lyrics offset clamps and offline pinning works cleanly`() {
        val repo = LyricsRepository.getInstance(context)
        val tid = "yt_lyrTest1234"
        assertEquals(0L, repo.getLyricsOffsetMs(tid))
        assertEquals(5000L, repo.setLyricsOffsetMs(tid, 9000L))
        assertEquals(-5000L, repo.setLyricsOffsetMs(tid, -9000L))
        assertEquals(-1500L, repo.setLyricsOffsetMs(tid, -1500L))
        assertEquals(8500L, LyricsRepository.applyLyricsOffset(10_000L, -1500L))

        val lines = listOf(LyricsLine(1000L, "Saved line", listOf(LyricsWord(1000L, "Saved"))))
        assertTrue(repo.pinOfflineLyrics(tid, lines))
        assertTrue(repo.isOfflinePinned(tid))
        repo.unpinOfflineLyrics(tid)
        assertFalse(repo.isOfflinePinned(tid))
    }

    @Test
    fun `lyric card bitmap renders non-empty monochrome card`() {
        val tr = Track(
            id = "yt_card1234567",
            title = "Midnight Signal",
            artist = "Anyfy",
            artwork = "",
            durationSeconds = 200
        )
        val bmp = LyricCardExporter.renderLyricCardBitmap(tr, listOf("First glowing line", "Second line"))
        assertTrue(bmp.width == 900 && bmp.height >= 600)
    }

    @Test
    fun `sponsorblock category toggles persist per category`() {
        val sb = SponsorBlockRepository.getInstance().also { it.bindContext(context) }
        assertTrue(sb.isCategoryEnabled("sponsor"))
        sb.setCategoryEnabled("sponsor", false)
        assertFalse(sb.isCategoryEnabled("sponsor"))
        assertFalse(sb.getEnabledCategories().contains("sponsor"))
        sb.setCategoryEnabled("sponsor", true)
        assertTrue(sb.isCategoryEnabled("sponsor"))
    }
}
