package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.PlaybackEventEntity
import com.example.data.repository.MusicRepository
import com.example.data.repository.PersistentSearchHistoryRepository
import com.example.service.PlaybackService
import com.example.service.analytics.AnalyticsEngine
import com.example.service.integrations.InMemoryRealtimeService
import com.example.service.onboarding.OnboardingCatalog
import com.example.viewmodel.MainViewModel
import com.example.viewmodel.SubScreenDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySearchHistoryRecapHubTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun searchHistory_persistsAcrossInstances_deduplicatesConsecutive_andRespectsLimit() {
        val repo1 = PersistentSearchHistoryRepository(context = context, dao = db.musicDao(), maxHistoryItems = 3)
        repo1.addRecentSearch("user_1", "Arijit Singh", "Artists")
        // Consecutive duplicate should not create a second entry
        repo1.addRecentSearch("user_1", "arijit singh", "Artists")
        repo1.addRecentSearch("user_1", "Midnight City", "Songs")
        repo1.addRecentSearch("user_1", "After Hours", "Albums")
        repo1.addRecentSearch("user_1", "Chill Mix", "Playlists")

        // New repository instance backed by same Room DAO simulates app restart
        val repo2 = PersistentSearchHistoryRepository(context = context, dao = db.musicDao(), maxHistoryItems = 3)
        val items = repo2.getRecentSearchItems("user_1")
        assertEquals(3, items.size)
        assertEquals("Chill Mix", items[0].query)
        assertEquals("Playlists", items[0].category)
        assertEquals("After Hours", items[1].query)
        assertEquals("Albums", items[1].category)
        assertEquals("Midnight City", items[2].query)
        assertEquals("Songs", items[2].category)

        // Remove single entry
        repo2.removeRecentSearch("user_1", "After Hours")
        val afterRemove = repo2.getRecentSearches("user_1")
        assertEquals(listOf("Chill Mix", "Midnight City"), afterRemove)

        // Clear all
        repo2.clearRecentSearches("user_1")
        assertTrue(repo2.getRecentSearchItems("user_1").isEmpty())
    }

    @Test
    fun searchHistory_doesNotPollutePlaybackAnalytics() = runTest {
        val repo = PersistentSearchHistoryRepository(context = context, dao = db.musicDao())
        repo.addRecentSearch("user_1", "Starboy", "Songs")
        repo.addRecentSearch("user_1", "Daft Punk", "Artists")

        val events = db.musicDao().getAllPlaybackEvents("user_1")
        assertTrue("Search queries must never create playback analytics events", events.isEmpty())
    }

    @Test
    fun migration8To9_preservesExistingUserData_andCreatesSearchHistoryTable() {
        val dbName = "migration_8_9_test.db"
        context.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `playlists` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `artwork` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `ownerName` TEXT NOT NULL DEFAULT '', `sourceType` TEXT NOT NULL DEFAULT 'USER_OWNED', `isEditable` INTEGER NOT NULL DEFAULT 1, `isSavedInLibrary` INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(`id`))")
                    db.execSQL("INSERT INTO `playlists` (`id`, `userId`, `name`, `description`, `artwork`, `createdAt`) VALUES ('pl_saved', 'u1', 'Roadtrip', '', '', 1000)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        AppDatabase.MIGRATION_8_9.migrate(rawDb)

        rawDb.query("SELECT name FROM playlists WHERE id = 'pl_saved'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Roadtrip", cursor.getString(0))
        }
        rawDb.execSQL("INSERT INTO `search_history` (`userId`, `query`, `category`, `searchedAtMs`) VALUES ('u1', 'Blinding Lights', 'Songs', 2000)")
        rawDb.query("SELECT query, category FROM search_history WHERE userId = 'u1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Blinding Lights", cursor.getString(0))
            assertEquals("Songs", cursor.getString(1))
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun recapHubSummary_emptyAndRealEvents_calculatesMonthsYearsAndDiscoveriesHonestly() {
        val emptySummary = AnalyticsEngine.buildRecapHubSummary(emptyList())
        assertEquals(0, emptySummary.overallReport.totalPlays)
        assertTrue(emptySummary.availableMonths.isEmpty())
        assertTrue(emptySummary.availableYears.isEmpty())
        assertTrue(emptySummary.recentlyDiscovered.isEmpty())

        val cal = Calendar.getInstance()
        cal.set(2025, Calendar.NOVEMBER, 15, 18, 0, 0)
        val nov2025 = cal.timeInMillis
        cal.set(2026, Calendar.JANUARY, 10, 20, 0, 0)
        val jan2026 = cal.timeInMillis

        val events = listOf(
            PlaybackEventEntity(
                videoId = "vid_1",
                title = "Song One",
                artist = "Artist A",
                album = "Album X",
                startedAtMs = nov2025,
                listenedMs = 180_000L,
                completed = true,
                userId = "u1"
            ),
            PlaybackEventEntity(
                videoId = "vid_2",
                title = "Song Two",
                artist = "Artist B",
                album = "Album Y",
                startedAtMs = jan2026,
                listenedMs = 240_000L,
                completed = true,
                userId = "u1"
            )
        )

        val summary = AnalyticsEngine.buildRecapHubSummary(events, nowMs = jan2026 + 1000L)
        assertEquals(2, summary.overallReport.totalPlays)
        assertEquals(7, summary.overallReport.totalMinutes)
        assertEquals(2, summary.availableMonths.size)
        assertEquals(2026, summary.availableMonths[0].year)
        assertEquals(Calendar.JANUARY, summary.availableMonths[0].monthZeroBased)
        assertEquals(2025, summary.availableMonths[1].year)
        assertEquals(Calendar.NOVEMBER, summary.availableMonths[1].monthZeroBased)
        assertEquals(listOf(2026, 2025), summary.availableYears.map { it.year })
        assertEquals("vid_2", summary.recentlyDiscovered.first().id)
    }

    @Test
    fun viewModel_recapHubLikedSongsAndSearchHistoryNavigationWork() = runTest {
        val musicRepo = MusicRepository(db.musicDao())
        val searchRepo = PersistentSearchHistoryRepository(context = context, dao = db.musicDao())
        val vm = MainViewModel(
            repository = musicRepo,
            playbackService = PlaybackService(),
            realtimeService = InMemoryRealtimeService(),
            searchHistoryRepository = searchRepo
        )
        advanceUntilIdle()

        // No fake hardcoded recent searches on fresh start
        assertTrue(vm.recentSearches.value.isEmpty())

        vm.addRecentSearch("Kesariya", "Songs")
        assertEquals(listOf("Kesariya"), vm.recentSearches.value)
        assertEquals("Songs", vm.recentSearchItems.value.first().category)

        vm.openRecapHub()
        assertTrue(vm.isRecapHubOpen.value)
        vm.closeRecapHub()
        assertFalse(vm.isRecapHubOpen.value)

        vm.openLikedSongsPlaylist()
        val topSub = vm.subScreenStack.value.lastOrNull()
        assertEquals(SubScreenDestination.PlaylistScreen("liked_songs_virtual"), topSub)
    }

    @Test
    fun onboardingCatalog_doesNotContainRadioBuilder() {
        val allText = OnboardingCatalog.buildChapters(isAdmin = true).flatMap { chapter ->
            listOf(chapter.title, chapter.subtitle, chapter.summary) +
                chapter.features.flatMap { listOf(it.name, it.description) }
        }
        assertTrue(allText.none { it.contains("Radio Builder", ignoreCase = true) })
    }
}
