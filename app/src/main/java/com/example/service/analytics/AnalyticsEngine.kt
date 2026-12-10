/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Analytics metrics, Listening Fingerprint, Clock & Wrapped story concepts adapted from
 * SimpMusic v2.7.0 (AnalyticsViewModel.kt, WrappedViewModel.kt) for Anyfy.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.service.analytics

import com.example.data.local.entity.PlaybackEventEntity
import com.example.model.Track
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class AnalyticsRange(val label: String, val days: Int?) {
    WEEK("7D", 7),
    MONTH("30D", 30),
    YEAR("1Y", 365),
    ALL_TIME("All", null)
}

data class RankedItemStat(
    val id: String,
    val title: String,
    val subtitle: String,
    val artwork: String,
    val plays: Int,
    val minutes: Int,
    val totalSeconds: Int = minutes * 60
)

data class MonthlyBarStat(
    val monthZeroBased: Int,
    val monthShort: String,
    val plays: Int,
    val minutes: Int
)

data class DailyBarStat(
    val dayOfMonth: Int,
    val label: String,
    val plays: Int,
    val minutes: Int,
    val totalSeconds: Int = minutes * 60
)

data class DecadeStat(
    val label: String,
    val plays: Int,
    val fraction: Float
)

data class FingerprintMetrics(
    val discovery: Float = 0f,
    val loyalty: Float = 0f,
    val depth: Float = 0f,
    val variety: Float = 0f,
    val cadence: Float = 0f
)

data class AnalyticsReport(
    val range: AnalyticsRange,
    val totalPlays: Int = 0,
    val totalMinutes: Int = 0,
    val uniqueSongs: Int = 0,
    val uniqueArtists: Int = 0,
    val minutesDeltaPct: Int? = null,
    val playsDeltaPct: Int? = null,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val completionRatePct: Int = 0,
    val hourlyMinutes: List<Float> = List(24) { 0f },
    val peakHour: Int? = null,
    val fingerprint: FingerprintMetrics = FingerprintMetrics(),
    val decades: List<DecadeStat> = emptyList(),
    val topSongs: List<RankedItemStat> = emptyList(),
    val topArtists: List<RankedItemStat> = emptyList(),
    val topAlbums: List<RankedItemStat> = emptyList()
)

data class MonthlyRecapReport(
    val year: Int,
    val monthZeroBased: Int,
    val monthLabel: String,
    val totalPlays: Int = 0,
    val totalMinutes: Int = 0,
    val deltaMinutesPct: Int? = null,
    val activeDays: Int = 0,
    val uniqueTracks: Int = 0,
    val uniqueArtists: Int = 0,
    val newDiscoveriesCount: Int = 0,
    val replayedTracksCount: Int = 0,
    val peakHourLabel: String = "N/A",
    val mostActiveDayLabel: String = "N/A",
    val dataStartLabel: String = "",
    val recordedSourceNote: String = "Measured from local Anyfy listening sessions",
    val topTracks: List<RankedItemStat> = emptyList(),
    val topArtists: List<RankedItemStat> = emptyList(),
    val topAlbums: List<RankedItemStat> = emptyList(),
    val totalSeconds: Int = totalMinutes * 60,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val peakDayDateLabel: String = "N/A",
    val dailyMinutes: List<DailyBarStat> = emptyList(),
    val recordedDateRange: String = "",
    val ytHistoryTracks: List<Track> = emptyList()
)

data class WrappedReport(
    val year: Int,
    val hasEnoughData: Boolean = false,
    val totalPlays: Int = 0,
    val totalMinutes: Int = 0,
    val activeDays: Int = 0,
    val uniqueArtists: Int = 0,
    val uniqueSongs: Int = 0,
    val newDiscoveriesCount: Int = 0,
    val replayedTracksCount: Int = 0,
    val topArtist: RankedItemStat? = null,
    val topSongs: List<RankedItemStat> = emptyList(),
    val topArtists: List<RankedItemStat> = emptyList(),
    val topAlbum: RankedItemStat? = null,
    val topAlbums: List<RankedItemStat> = emptyList(),
    val monthlyMinutes: List<MonthlyBarStat> = emptyList(),
    val peakHourLabel: String = "N/A",
    val mostActiveDayLabel: String = "N/A",
    val dataStartLabel: String = "",
    val recordedSourceNote: String = "Measured from local Anyfy listening sessions",
    val personaTitle: String = "The Explorer",
    val personaDescription: String = "",
    val totalSeconds: Int = totalMinutes * 60,
    val completionRatePct: Int = 0,
    val currentStreakDays: Int = 0,
    val longestStreakDays: Int = 0,
    val peakDayDateLabel: String = "N/A"
)

data class RecapMonthSummary(
    val year: Int,
    val monthZeroBased: Int,
    val label: String,
    val totalPlays: Int,
    val totalMinutes: Int
)

data class RecapYearSummary(
    val year: Int,
    val totalPlays: Int,
    val totalMinutes: Int,
    val uniqueArtists: Int
)

data class RecapHubSummary(
    val overallReport: AnalyticsReport = AnalyticsReport(AnalyticsRange.ALL_TIME),
    val availableMonths: List<RecapMonthSummary> = emptyList(),
    val availableYears: List<RecapYearSummary> = emptyList(),
    val recentlyDiscovered: List<RankedItemStat> = emptyList()
)

object AnalyticsEngine {
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val MIN_QUALIFYING_MS = 10_000L

    private val GENERIC_ALBUM_NAMES = setOf(
        "single",
        "unknown album",
        "unknown",
        "ep",
        "album",
        "flins records",
        "youtube stream",
        "shared"
    )

    private fun isValidTelemetryEvent(ev: PlaybackEventEntity): Boolean =
        ev.videoId.isNotBlank() && ev.startedAtMs > 0L && ev.listenedMs >= MIN_QUALIFYING_MS

    fun buildAnalyticsReport(
        allEvents: List<PlaybackEventEntity>,
        range: AnalyticsRange,
        nowMs: Long = System.currentTimeMillis()
    ): AnalyticsReport {
        val validEvents = allEvents.filter(::isValidTelemetryEvent)
        val days = range.days
        val windowStart = if (days != null) nowMs - days * DAY_MS else Long.MIN_VALUE
        val current = validEvents.filter { it.startedAtMs in windowStart..nowMs }
        if (current.isEmpty()) {
            return AnalyticsReport(range = range)
        }

        val previous = if (days != null) {
            val prevStart = windowStart - days * DAY_MS
            validEvents.filter { it.startedAtMs >= prevStart && it.startedAtMs < windowStart }
        } else emptyList()

        val totalPlays = current.size
        val totalMs = current.sumOf { it.listenedMs.coerceAtLeast(0L) }
        val totalMinutes = (totalMs / 60_000L).toInt()
        val uniqueSongs = current.map { it.videoId }.distinct().size
        val uniqueArtists = current.map { it.artist.trim().lowercase() }.filter { it.isNotBlank() }.distinct().size

        val prevMin = (previous.sumOf { it.listenedMs.coerceAtLeast(0L) } / 60_000L).toInt()
        val minutesDeltaPct = if (previous.isNotEmpty() && prevMin > 0) {
            (((totalMinutes - prevMin).toFloat() / prevMin) * 100f).roundToInt()
        } else null

        val playsDeltaPct = if (previous.isNotEmpty() && days != null) {
            (((totalPlays - previous.size).toFloat() / previous.size.coerceAtLeast(1)) * 100f).roundToInt()
        } else null

        val completedCount = current.count { it.completed }
        val completionRatePct = ((completedCount.toFloat() / totalPlays.coerceAtLeast(1)) * 100f).roundToInt()

        val cal = Calendar.getInstance()
        val hourlyMs = LongArray(24)
        val dayKeys = sortedSetOf<Int>()
        for (ev in current) {
            cal.timeInMillis = ev.startedAtMs
            val hr = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            hourlyMs[hr] += ev.listenedMs.coerceAtLeast(0L)
            dayKeys.add(cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR))
        }
        val hourlyMinutes = hourlyMs.map { it / 60_000f }
        val peakHour = hourlyMs.indices.maxByOrNull { hourlyMs[it] }?.takeIf { hourlyMs[it] > 0L }

        val (curStreak, maxStreak) = computeStreaks(current.map { it.startedAtMs }, nowMs)

        val topSongs = aggregateSongs(current).take(15)
        val topArtists = aggregateArtists(current).take(10)
        val topAlbums = aggregateAlbums(current).take(10)

        val topArtistShare = if (totalPlays > 0 && topArtists.isNotEmpty()) {
            topArtists.first().plays.toFloat() / totalPlays
        } else 0f
        val rangeDays = (days ?: dayKeys.size.coerceAtLeast(1)).coerceAtLeast(1)
        val fingerprint = FingerprintMetrics(
            discovery = (uniqueSongs.toFloat() / totalPlays).coerceIn(0f, 1f),
            loyalty = topArtistShare.coerceIn(0f, 1f),
            depth = (completedCount.toFloat() / totalPlays).coerceIn(0f, 1f),
            variety = (uniqueArtists.toFloat() / totalPlays).coerceIn(0f, 1f),
            cadence = (dayKeys.size.toFloat() / rangeDays).coerceIn(0f, 1f)
        )

        val decades = computeDecades(current)

        return AnalyticsReport(
            range = range,
            totalPlays = totalPlays,
            totalMinutes = totalMinutes,
            uniqueSongs = uniqueSongs,
            uniqueArtists = uniqueArtists,
            minutesDeltaPct = minutesDeltaPct,
            playsDeltaPct = playsDeltaPct,
            currentStreakDays = curStreak,
            longestStreakDays = maxStreak,
            completionRatePct = completionRatePct,
            hourlyMinutes = hourlyMinutes,
            peakHour = peakHour,
            fingerprint = fingerprint,
            decades = decades,
            topSongs = topSongs,
            topArtists = topArtists,
            topAlbums = topAlbums
        )
    }

    fun buildMonthlyRecap(
        allEvents: List<PlaybackEventEntity>,
        year: Int,
        monthZeroBased: Int,
        nowMs: Long = System.currentTimeMillis()
    ): MonthlyRecapReport {
        val validAllEvents = allEvents.filter(::isValidTelemetryEvent)
        val monthNames = DateFormatSymbols(Locale.ENGLISH).months
        val label = "${monthNames.getOrElse(monthZeroBased) { "Month" }} $year"

        val currentEvents = filterByYearMonth(validAllEvents, year, monthZeroBased)
        val prevCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            add(Calendar.MONTH, -1)
        }
        val prevEvents = filterByYearMonth(validAllEvents, prevCal.get(Calendar.YEAR), prevCal.get(Calendar.MONTH))

        val totalMs = currentEvents.sumOf { it.listenedMs.coerceAtLeast(0L) }
        val totalMin = (totalMs / 60_000L).toInt()
        val totalSeconds = (totalMs / 1_000L).toInt()
        val prevMin = (prevEvents.sumOf { it.listenedMs.coerceAtLeast(0L) } / 60_000L).toInt()
        val delta = if (prevEvents.isNotEmpty() && prevMin > 0) {
            (((totalMin - prevMin).toFloat() / prevMin) * 100f).roundToInt()
        } else null

        val cal = Calendar.getInstance()
        val monthStartCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val monthStartMs = monthStartCal.timeInMillis
        val daysInMonth = monthStartCal.getActualMaximum(Calendar.DAY_OF_MONTH).coerceAtLeast(28)
        val monthEndMs = (monthStartCal.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, daysInMonth)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis

        val previouslyHeardIds = validAllEvents
            .asSequence()
            .filter { it.startedAtMs < monthStartMs }
            .map { it.videoId }
            .toSet()

        val dayGroups = currentEvents.groupBy { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.DAY_OF_MONTH)
        }
        val activeDays = dayGroups.size

        val shortMonth = DateFormatSymbols(Locale.ENGLISH).shortMonths.getOrElse(monthZeroBased) { "M" }.take(3)
        val dailyMinutes = (1..daysInMonth).map { day ->
            val evs = dayGroups[day].orEmpty()
            val dMs = evs.sumOf { it.listenedMs.coerceAtLeast(0L) }
            DailyBarStat(
                dayOfMonth = day,
                label = day.toString(),
                plays = evs.size,
                minutes = (dMs / 60_000L).toInt(),
                totalSeconds = (dMs / 1_000L).toInt()
            )
        }

        val peakDayEntry = dayGroups.entries.maxWithOrNull(
            compareBy<Map.Entry<Int, List<PlaybackEventEntity>>> { entry ->
                entry.value.sumOf { it.listenedMs.coerceAtLeast(0L) }
            }.thenBy { it.value.size }
        )
        val peakDayDateLabel = peakDayEntry?.let { "$shortMonth ${it.key}, $year" } ?: "N/A"

        val (curStreak, maxStreak) = computeStreaks(
            currentEvents.map { it.startedAtMs },
            minOf(nowMs, monthEndMs)
        )

        val currentTrackGroups = currentEvents.groupBy { it.videoId }
        val uniqueTracks = currentTrackGroups.size
        val uniqueArtists = currentEvents.map { it.artist.trim().lowercase() }.filter { it.isNotBlank() }.distinct().size
        val newDiscoveries = currentTrackGroups.keys.count { it !in previouslyHeardIds }
        val replayedTracks = currentTrackGroups.count { it.value.size > 1 }
        val peakHourLabel = computePeakHourLabel(currentEvents)
        val mostActiveDayLabel = computeMostActiveWeekdayLabel(currentEvents)

        val fmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
        val earliestMonthMs = currentEvents.minOfOrNull { it.startedAtMs }
        val dataStartLabel = earliestMonthMs?.let {
            "Recording since ${fmt.format(Date(it))}"
        } ?: ""
        val minAllMs = validAllEvents.minOfOrNull { it.startedAtMs }
        val maxAllMs = validAllEvents.maxOfOrNull { it.startedAtMs }
        val recordedDateRange = if (minAllMs != null && maxAllMs != null) {
            "Anyfy tracking window: ${fmt.format(Date(minAllMs))} – ${fmt.format(Date(maxAllMs))}"
        } else ""

        return MonthlyRecapReport(
            year = year,
            monthZeroBased = monthZeroBased,
            monthLabel = label,
            totalPlays = currentEvents.size,
            totalMinutes = totalMin,
            deltaMinutesPct = delta,
            activeDays = activeDays,
            uniqueTracks = uniqueTracks,
            uniqueArtists = uniqueArtists,
            newDiscoveriesCount = newDiscoveries,
            replayedTracksCount = replayedTracks,
            peakHourLabel = peakHourLabel,
            mostActiveDayLabel = mostActiveDayLabel,
            dataStartLabel = dataStartLabel,
            recordedSourceNote = "Genuine Anyfy local listening sessions (YTM history excluded from totals)",
            topTracks = aggregateSongs(currentEvents).take(20),
            topArtists = aggregateArtists(currentEvents).take(10),
            topAlbums = aggregateAlbums(currentEvents).take(10),
            totalSeconds = totalSeconds,
            currentStreakDays = curStreak,
            longestStreakDays = maxStreak,
            peakDayDateLabel = peakDayDateLabel,
            dailyMinutes = dailyMinutes,
            recordedDateRange = recordedDateRange
        )
    }

    fun buildWrappedReport(
        allEvents: List<PlaybackEventEntity>,
        year: Int,
        nowMs: Long = System.currentTimeMillis()
    ): WrappedReport {
        val validAllEvents = allEvents.filter(::isValidTelemetryEvent)
        val cal = Calendar.getInstance()
        val yearEvents = validAllEvents.filter { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.YEAR) == year
        }
        val totalPlays = yearEvents.size
        val totalMs = yearEvents.sumOf { it.listenedMs.coerceAtLeast(0L) }
        val totalMinutes = (totalMs / 60_000L).toInt()
        val totalSeconds = (totalMs / 1_000L).toInt()
        val fmt = SimpleDateFormat("MMM d, yyyy", Locale.US)
        val earliestMs = yearEvents.minOfOrNull { it.startedAtMs }
        val dataStartLabel = earliestMs?.let {
            "Recording since ${fmt.format(Date(it))}"
        } ?: ""

        if (totalPlays < 5 || totalMinutes < 5) {
            return WrappedReport(
                year = year,
                hasEnoughData = false,
                totalPlays = totalPlays,
                totalMinutes = totalMinutes,
                totalSeconds = totalSeconds,
                dataStartLabel = dataStartLabel
            )
        }

        val activeDays = yearEvents.map { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.DAY_OF_YEAR)
        }.distinct().size

        val peakLabel = computePeakHourLabel(yearEvents)
        val peakHr = yearEvents.groupingBy { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        }.eachCount().maxByOrNull { it.value }?.key ?: 12

        val mostActiveDayLabel = computeMostActiveWeekdayLabel(yearEvents)

        val topSongs = aggregateSongs(yearEvents).take(10)
        val topArtists = aggregateArtists(yearEvents).take(10)
        val topAlbums = aggregateAlbums(yearEvents).take(10)

        val yearStartMs = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, Calendar.JANUARY)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val previouslyHeardIds = validAllEvents
            .asSequence()
            .filter { it.startedAtMs < yearStartMs }
            .map { it.videoId }
            .toSet()

        val trackGroups = yearEvents.groupBy { it.videoId }
        val uniqueSongs = trackGroups.size
        val newDiscoveriesCount = trackGroups.keys.count { it !in previouslyHeardIds }
        val replayedTracksCount = trackGroups.count { it.value.size > 1 }
        val uniqueArtists = yearEvents.map { it.artist.trim().lowercase() }.filter { it.isNotBlank() }.distinct().size
        val discoveryRatio = uniqueSongs.toFloat() / totalPlays.coerceAtLeast(1)

        val shortMonths = DateFormatSymbols(Locale.ENGLISH).shortMonths
        val monthlyGroups = yearEvents.groupBy { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.MONTH).coerceIn(0, 11)
        }
        val monthlyMinutes = (0..11).map { m ->
            val evs = monthlyGroups[m].orEmpty()
            val mins = (evs.sumOf { it.listenedMs.coerceAtLeast(0L) } / 60_000L).toInt()
            MonthlyBarStat(
                monthZeroBased = m,
                monthShort = shortMonths.getOrElse(m) { "" }.take(3),
                plays = evs.size,
                minutes = mins
            )
        }

        val (personaTitle, personaDesc) = when {
            peakHr >= 22 || peakHr <= 4 -> "Night Signal" to "Most of your listening peaked after dark around $peakLabel."
            discoveryRatio >= 0.72f -> "Sound Explorer" to "You sampled $uniqueSongs distinct tracks across $uniqueArtists artists."
            (topArtists.firstOrNull()?.plays ?: 0) >= totalPlays * 0.25 ->
                "Devoted Listener" to "${topArtists.firstOrNull()?.title ?: "Your top artist"} anchored a quarter of your sessions."
            else -> "Balanced Curator" to "You rotated steadily across favorites while folding in new finds."
        }

        val completionRatePct = ((yearEvents.count { it.completed }.toFloat() / totalPlays.coerceAtLeast(1)) * 100f).roundToInt()
        val yearEndMs = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, Calendar.DECEMBER)
            set(Calendar.DAY_OF_MONTH, 31)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
        val (curStreak, maxStreak) = computeStreaks(yearEvents.map { it.startedAtMs }, minOf(nowMs, yearEndMs))

        val dayGroups = yearEvents.groupBy { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.DAY_OF_YEAR)
        }
        val peakYearDayEntry = dayGroups.entries.maxWithOrNull(
            compareBy<Map.Entry<Int, List<PlaybackEventEntity>>> { entry ->
                entry.value.sumOf { it.listenedMs.coerceAtLeast(0L) }
            }.thenBy { it.value.size }
        )
        val peakDayDateLabel = peakYearDayEntry?.value?.firstOrNull()?.startedAtMs?.let { ts ->
            SimpleDateFormat("MMM d", Locale.US).format(Date(ts))
        } ?: "N/A"

        return WrappedReport(
            year = year,
            hasEnoughData = true,
            totalPlays = totalPlays,
            totalMinutes = totalMinutes,
            activeDays = activeDays,
            uniqueArtists = uniqueArtists,
            uniqueSongs = uniqueSongs,
            newDiscoveriesCount = newDiscoveriesCount,
            replayedTracksCount = replayedTracksCount,
            topArtist = topArtists.firstOrNull(),
            topSongs = topSongs,
            topArtists = topArtists,
            topAlbum = topAlbums.firstOrNull(),
            topAlbums = topAlbums,
            monthlyMinutes = monthlyMinutes,
            peakHourLabel = peakLabel,
            mostActiveDayLabel = mostActiveDayLabel,
            dataStartLabel = dataStartLabel,
            recordedSourceNote = "Genuine Anyfy local listening telemetry (${year} local calendar)",
            personaTitle = personaTitle,
            personaDescription = personaDesc,
            totalSeconds = totalSeconds,
            completionRatePct = completionRatePct,
            currentStreakDays = curStreak,
            longestStreakDays = maxStreak,
            peakDayDateLabel = peakDayDateLabel
        )
    }

    private fun computePeakHourLabel(events: List<PlaybackEventEntity>): String {
        if (events.isEmpty()) return "N/A"
        val cal = Calendar.getInstance()
        val hourlyMs = LongArray(24)
        events.forEach { ev ->
            cal.timeInMillis = ev.startedAtMs
            val hr = cal.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
            hourlyMs[hr] += ev.listenedMs.coerceAtLeast(1_000L)
        }
        val peakHr = hourlyMs.indices.maxByOrNull { hourlyMs[it] } ?: return "N/A"
        if (hourlyMs[peakHr] <= 0L) return "N/A"
        return String.format(Locale.US, "%02d:00 – %02d:00", peakHr, (peakHr + 1) % 24)
    }

    private fun computeMostActiveWeekdayLabel(events: List<PlaybackEventEntity>): String {
        if (events.isEmpty()) return "N/A"
        val cal = Calendar.getInstance()
        val weekdayMs = mutableMapOf<Int, Long>()
        events.forEach { ev ->
            cal.timeInMillis = ev.startedAtMs
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            weekdayMs[dow] = (weekdayMs[dow] ?: 0L) + ev.listenedMs.coerceAtLeast(1_000L)
        }
        val bestDow = weekdayMs.maxByOrNull { it.value }?.key ?: return "N/A"
        val weekdays = DateFormatSymbols(Locale.ENGLISH).weekdays
        return weekdays.getOrElse(bestDow) { "N/A" }.ifBlank { "N/A" }
    }

    private fun filterByYearMonth(
        events: List<PlaybackEventEntity>,
        year: Int,
        monthZeroBased: Int
    ): List<PlaybackEventEntity> {
        val cal = Calendar.getInstance()
        return events.filter { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.YEAR) == year && cal.get(Calendar.MONTH) == monthZeroBased
        }
    }

    private fun aggregateSongs(events: List<PlaybackEventEntity>): List<RankedItemStat> {
        return events.groupBy { it.videoId }.map { (vid, grp) ->
            val first = grp.firstOrNull { it.artwork.isNotBlank() } ?: grp.first()
            val totalMs = grp.sumOf { it.listenedMs.coerceAtLeast(0L) }
            val mins = (totalMs / 60_000L).toInt()
            val secs = (totalMs / 1_000L).toInt()
            RankedItemStat(
                id = vid,
                title = first.title.ifBlank { "Untitled Track" },
                subtitle = first.artist.ifBlank { "Unknown Artist" },
                artwork = grp.firstOrNull { it.artwork.isNotBlank() }?.artwork ?: "",
                plays = grp.size,
                minutes = mins,
                totalSeconds = secs
            )
        }.sortedWith(compareByDescending<RankedItemStat> { it.plays }.thenByDescending { it.totalSeconds })
    }

    private fun aggregateArtists(events: List<PlaybackEventEntity>): List<RankedItemStat> {
        return events.filter { it.artist.isNotBlank() && !it.artist.equals("Unknown Artist", ignoreCase = true) }
            .groupBy { it.artist.trim().lowercase() }
            .map { (_, grp) ->
                val first = grp.first()
                val resolvedId = grp.firstOrNull { it.artistId.isNotBlank() }?.artistId ?: first.artist
                val totalMs = grp.sumOf { it.listenedMs.coerceAtLeast(0L) }
                val mins = (totalMs / 60_000L).toInt()
                val secs = (totalMs / 1_000L).toInt()
                RankedItemStat(
                    id = resolvedId,
                    title = first.artist.trim(),
                    subtitle = "${grp.map { it.videoId }.distinct().size} tracks",
                    // Do not substitute track artwork when real artist portrait is unknown
                    artwork = "",
                    plays = grp.size,
                    minutes = mins,
                    totalSeconds = secs
                )
            }
            .sortedWith(compareByDescending<RankedItemStat> { it.plays }.thenByDescending { it.totalSeconds })
    }

    private fun aggregateAlbums(events: List<PlaybackEventEntity>): List<RankedItemStat> {
        return events.filter {
            val trimmed = it.album.trim()
            trimmed.isNotBlank() && trimmed.lowercase(Locale.US) !in GENERIC_ALBUM_NAMES
        }
            .groupBy { it.albumId.ifBlank { it.album.trim().lowercase(Locale.US) } }
            .map { (aid, grp) ->
                val first = grp.first()
                val totalMs = grp.sumOf { it.listenedMs.coerceAtLeast(0L) }
                val mins = (totalMs / 60_000L).toInt()
                val secs = (totalMs / 1_000L).toInt()
                RankedItemStat(
                    id = aid,
                    title = first.album.trim(),
                    subtitle = first.artist,
                    artwork = grp.firstOrNull { it.artwork.isNotBlank() }?.artwork ?: "",
                    plays = grp.size,
                    minutes = mins,
                    totalSeconds = secs
                )
            }
            .sortedWith(compareByDescending<RankedItemStat> { it.plays }.thenByDescending { it.totalSeconds })
    }

    private fun computeDecades(events: List<PlaybackEventEntity>): List<DecadeStat> {
        val withYears = events.mapNotNull { ev ->
            val yr = ev.releaseYear.trim().take(4).toIntOrNull()
            if (yr != null && yr in 1920..2035) "${(yr / 10) * 10}s" else null
        }
        if (withYears.isEmpty()) return emptyList()
        val total = withYears.size.toFloat()
        return withYears.groupingBy { it }.eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { (decade, cnt) -> DecadeStat(label = decade, plays = cnt, fraction = (cnt / total).coerceIn(0f, 1f)) }
    }

    private fun localDayKey(timestampMs: Long): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        return cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
    }

    private fun isNextLocalDay(prevDayKey: Int, nextDayKey: Int): Boolean {
        val prevCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, prevDayKey / 1000)
            set(Calendar.DAY_OF_YEAR, prevDayKey % 1000)
            add(Calendar.DAY_OF_YEAR, 1)
        }
        val expectedNext = prevCal.get(Calendar.YEAR) * 1000 + prevCal.get(Calendar.DAY_OF_YEAR)
        return expectedNext == nextDayKey
    }

    private fun computeStreaks(timestampsMs: List<Long>, nowMs: Long): Pair<Int, Int> {
        if (timestampsMs.isEmpty()) return 0 to 0
        val dayKeys = timestampsMs.map { localDayKey(it) }.distinct().sorted()
        if (dayKeys.isEmpty()) return 0 to 0
        var longest = 1
        var run = 1
        for (i in 1 until dayKeys.size) {
            if (isNextLocalDay(dayKeys[i - 1], dayKeys[i])) {
                run++
                if (run > longest) longest = run
            } else {
                run = 1
            }
        }
        val todayKey = localDayKey(nowMs)
        val yesterdayCal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val yesterdayKey = yesterdayCal.get(Calendar.YEAR) * 1000 + yesterdayCal.get(Calendar.DAY_OF_YEAR)
        val last = dayKeys.last()
        var current = 0
        if (last == todayKey || last == yesterdayKey) {
            current = 1
            for (i in dayKeys.lastIndex - 1 downTo 0) {
                if (isNextLocalDay(dayKeys[i], dayKeys[i + 1])) current++ else break
            }
        }
        return current to longest
    }

    fun buildRecapHubSummary(
        allEvents: List<PlaybackEventEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): RecapHubSummary {
        val valid = allEvents.filter(::isValidTelemetryEvent)
        if (valid.isEmpty()) {
            return RecapHubSummary()
        }
        val overall = buildAnalyticsReport(valid, AnalyticsRange.ALL_TIME, nowMs)
        val cal = Calendar.getInstance()
        val monthFormat = SimpleDateFormat("MMMM yyyy", Locale.getDefault())

        val monthGroups = valid.groupBy { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.YEAR) to cal.get(Calendar.MONTH)
        }
        val months = monthGroups.entries
            .sortedWith(compareByDescending<Map.Entry<Pair<Int, Int>, List<PlaybackEventEntity>>> { it.key.first }
                .thenByDescending { it.key.second })
            .map { (ym, list) ->
                cal.set(Calendar.YEAR, ym.first)
                cal.set(Calendar.MONTH, ym.second)
                cal.set(Calendar.DAY_OF_MONTH, 1)
                RecapMonthSummary(
                    year = ym.first,
                    monthZeroBased = ym.second,
                    label = monthFormat.format(cal.time),
                    totalPlays = list.size,
                    totalMinutes = (list.sumOf { it.listenedMs.coerceAtLeast(0L) } / 60_000L).toInt()
                )
            }

        val yearGroups = valid.groupBy { ev ->
            cal.timeInMillis = ev.startedAtMs
            cal.get(Calendar.YEAR)
        }
        val years = yearGroups.entries
            .sortedByDescending { it.key }
            .map { (yr, list) ->
                RecapYearSummary(
                    year = yr,
                    totalPlays = list.size,
                    totalMinutes = (list.sumOf { it.listenedMs.coerceAtLeast(0L) } / 60_000L).toInt(),
                    uniqueArtists = list.map { it.artist.trim().lowercase() }.filter { it.isNotBlank() }.distinct().size
                )
            }

        // Recently discovered tracks: tracks ordered by when the user first listened to them
        val discovered = valid.groupBy { it.videoId }
            .mapValues { (_, list) ->
                val firstSeen = list.minOf { it.startedAtMs }
                val latest = list.maxByOrNull { it.startedAtMs } ?: list.first()
                val totalSec = (list.sumOf { it.listenedMs.coerceAtLeast(0L) } / 1000L).toInt()
                firstSeen to RankedItemStat(
                    id = latest.videoId,
                    title = latest.title,
                    subtitle = latest.artist,
                    artwork = latest.artwork,
                    plays = list.size,
                    minutes = totalSec / 60,
                    totalSeconds = totalSec
                )
            }
            .values
            .sortedByDescending { it.first }
            .map { it.second }
            .take(10)

        return RecapHubSummary(
            overallReport = overall,
            availableMonths = months,
            availableYears = years,
            recentlyDiscovered = discovered
        )
    }
}
