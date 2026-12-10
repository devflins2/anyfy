package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaybackEventEntity
import com.example.model.Track
import com.example.service.analytics.AnalyticsEngine
import com.example.service.analytics.AnalyticsRange
import com.example.service.analytics.AnalyticsRepository
import com.example.ui.screens.analytics.ReceiptBitmapExporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase6AnalyticsRecapWrappedTest {

    private lateinit var db: AppDatabase
    private lateinit var analyticsRepo: AnalyticsRepository

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        analyticsRepo = AnalyticsRepository(db.musicDao())
    }

    private fun eventAt(
        videoId: String,
        title: String,
        artist: String,
        album: String = "Album A",
        year: Int = 2026,
        monthZeroBased: Int = Calendar.MAY,
        day: Int = 10,
        hour: Int = 23,
        listenedMs: Long = 180_000L,
        completed: Boolean = true,
        releaseYear: String = "2023"
    ): PlaybackEventEntity {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 15)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return PlaybackEventEntity(
            videoId = videoId,
            title = title,
            artist = artist,
            artistId = "art_$artist",
            album = album,
            albumId = "alb_$album",
            artwork = "",
            releaseYear = releaseYear,
            startedAtMs = cal.timeInMillis,
            listenedMs = listenedMs,
            completed = completed,
            userId = "u1"
        )
    }

    @Test
    fun `analytics engine computes totals streaks clock fingerprint and decades accurately`() {
        val dayMs = 24L * 60L * 60L * 1000L
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.MAY, 12, 23, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowMs = cal.timeInMillis
        val events = listOf(
            eventAt("t1", "Song One", "Artist A", day = 10, hour = 23, listenedMs = 180_000L, releaseYear = "2022"),
            eventAt("t1", "Song One", "Artist A", day = 11, hour = 23, listenedMs = 240_000L, releaseYear = "2022"),
            eventAt("t2", "Song Two", "Artist B", day = 12, hour = 14, listenedMs = 120_000L, completed = false, releaseYear = "2018")
        )

        val report = AnalyticsEngine.buildAnalyticsReport(events, AnalyticsRange.WEEK, nowMs)
        assertEquals(3, report.totalPlays)
        assertEquals(9, report.totalMinutes)
        assertEquals(2, report.uniqueSongs)
        assertEquals(2, report.uniqueArtists)
        assertEquals(3, report.longestStreakDays)
        assertEquals(23, report.peakHour)
        assertEquals(67, report.completionRatePct)
        assertTrue(report.fingerprint.discovery > 0.5f)
        assertEquals("2020s", report.decades.first().label)
        assertTrue(report.hourlyMinutes[23] >= 6.9f)
    }

    @Test
    fun `monthly recap and yearly wrapped handle sufficient and insufficient data honestly`() {
        val sparse = listOf(eventAt("t1", "Only One", "Artist X", listenedMs = 60_000L))
        val sparseWrapped = AnalyticsEngine.buildWrappedReport(sparse, 2026)
        assertFalse(sparseWrapped.hasEnoughData)

        val rich = listOf(
            eventAt("t1", "Track 1", "Artist X", monthZeroBased = Calendar.APRIL, day = 5, listenedMs = 180_000L),
            eventAt("t1", "Track 1", "Artist X", monthZeroBased = Calendar.MAY, day = 1, listenedMs = 180_000L),
            eventAt("t1", "Track 1", "Artist X", monthZeroBased = Calendar.MAY, day = 2, listenedMs = 180_000L),
            eventAt("t2", "Track 2", "Artist Y", monthZeroBased = Calendar.MAY, day = 3, listenedMs = 240_000L),
            eventAt("t3", "Track 3", "Artist Z", monthZeroBased = Calendar.MAY, day = 4, listenedMs = 180_000L)
        )
        val wrapped = AnalyticsEngine.buildWrappedReport(rich, 2026)
        assertTrue(wrapped.hasEnoughData)
        assertEquals(5, wrapped.totalPlays)
        assertEquals("Artist X", wrapped.topArtist?.title)

        val mayRecap = AnalyticsEngine.buildMonthlyRecap(rich, 2026, Calendar.MAY)
        assertEquals(4, mayRecap.totalPlays)
        assertEquals(13, mayRecap.totalMinutes)
        assertNotNull(mayRecap.deltaMinutesPct)
        assertTrue(mayRecap.deltaMinutesPct!! > 0)
    }

    @Test
    fun `analytics repository enforces 10s threshold and supports pruning`() = runBlocking {
        val track = Track(
            id = "yt_abc123def45",
            title = "Threshold Test",
            artist = "Tester",
            artwork = "",
            durationSeconds = 100
        )
        assertFalse(analyticsRepo.recordListeningSession("u1", track, 1000L, 5_000L))
        assertTrue(analyticsRepo.recordListeningSession("u1", track, 2000L, 80_000L))

        val stored = analyticsRepo.getAllEvents("u1")
        assertEquals(1, stored.size)
        assertTrue(stored[0].completed)

        analyticsRepo.clearAllHistory("u1")
        assertEquals(0, analyticsRepo.getAllEvents("u1").size)
    }

    @Test
    fun `receipt and wrapped bitmaps render non-empty images`() {
        val report = AnalyticsEngine.buildAnalyticsReport(
            listOf(
                eventAt("t1", "Alpha", "One", listenedMs = 180_000L),
                eventAt("t2", "Beta", "Two", listenedMs = 240_000L)
            ),
            AnalyticsRange.MONTH
        )
        val receipt = ReceiptBitmapExporter.renderReceiptBitmap(report, "Gaurav")
        assertTrue(receipt.width > 500 && receipt.height > 400)

        val wrapped = AnalyticsEngine.buildWrappedReport(
            List(5) { idx -> eventAt("t$idx", "Track $idx", "Artist $idx", day = idx + 1, listenedMs = 180_000L) },
            2026
        )
        val card = ReceiptBitmapExporter.renderWrappedCardBitmap(wrapped, "Gaurav")
        assertTrue(card.width > 500 && card.height > 500)
    }
}
