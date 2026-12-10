/*
 * Copyright (C) 2024–2026 Nguyễn Đức Tuấn Minh (maxrave-dev) <ndtminh2608@gmail.com>
 * Story-based Yearly Wrapped UI adapted from SimpMusic v2.7.0 (WrappedScreen.kt)
 * for Anyfy monochrome dark design.
 *
 * Licensed under the GNU General Public License Version 3.0 (GPL-3.0-only).
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *     https://www.gnu.org/licenses/gpl-3.0.html
 */

package com.example.ui.screens.analytics

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.service.analytics.WrappedReport
import com.example.ui.components.EmptyState
import com.example.ui.components.GlassButton
import com.example.ui.components.GlassButtonVariant
import com.example.ui.components.GlassIconButton
import com.example.ui.theme.FlinsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class WrappedSlideKind {
    INTRO,
    TOTAL_TIME,
    SONGS_PLAYED,
    TOP_SONG,
    TOP_ARTIST,
    TOP_ALBUM,
    TOP_5_SONGS,
    TOP_ARTISTS,
    ACTIVE_DAY,
    HABITS,
    MONTHLY_TIMELINE,
    SUMMARY
}

internal fun buildWrappedSlides(report: WrappedReport): List<WrappedSlideKind> {
    if (!report.hasEnoughData) return emptyList()
    return buildList {
        add(WrappedSlideKind.INTRO)
        add(WrappedSlideKind.TOTAL_TIME)
        add(WrappedSlideKind.SONGS_PLAYED)
        if (report.topSongs.isNotEmpty()) add(WrappedSlideKind.TOP_SONG)
        if (report.topArtist != null) add(WrappedSlideKind.TOP_ARTIST)
        if (report.topAlbum != null) add(WrappedSlideKind.TOP_ALBUM)
        if (report.topSongs.isNotEmpty()) add(WrappedSlideKind.TOP_5_SONGS)
        if (report.topArtists.isNotEmpty()) add(WrappedSlideKind.TOP_ARTISTS)
        if (report.mostActiveDayLabel != "N/A" || report.peakDayDateLabel != "N/A") {
            add(WrappedSlideKind.ACTIVE_DAY)
        }
        add(WrappedSlideKind.HABITS)
        if (report.monthlyMinutes.any { it.minutes > 0 || it.plays > 0 }) {
            add(WrappedSlideKind.MONTHLY_TIMELINE)
        }
        add(WrappedSlideKind.SUMMARY)
    }
}

private val wrappedAccentCache = object : LinkedHashMap<String, Color>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?): Boolean = size > 12
}

private val defaultMonochromeGlow = Color(0xFF707070)

internal fun extractReadableAccentColor(bitmap: Bitmap): Color {
    val stepX = (bitmap.width / 12).coerceAtLeast(1)
    val stepY = (bitmap.height / 12).coerceAtLeast(1)
    var bestColor = defaultMonochromeGlow
    var bestScore = -1f
    var rSum = 0L
    var gSum = 0L
    var bSum = 0L
    var count = 0
    for (y in 0 until bitmap.height step stepY) {
        for (x in 0 until bitmap.width step stepX) {
            val px = bitmap.getPixel(x, y)
            if (android.graphics.Color.alpha(px) < 128) continue
            val r = android.graphics.Color.red(px)
            val g = android.graphics.Color.green(px)
            val b = android.graphics.Color.blue(px)
            rSum += r
            gSum += g
            bSum += b
            count++
            val hsv = FloatArray(3)
            android.graphics.Color.RGBToHSV(r, g, b, hsv)
            val sat = hsv[1]
            val valLum = hsv[2]
            if (valLum in 0.22f..0.92f) {
                val score = sat * 1.4f + valLum * 0.4f
                if (score > bestScore) {
                    bestScore = score
                    hsv[1] = (sat * 0.78f).coerceIn(0.18f, 0.68f)
                    hsv[2] = valLum.coerceIn(0.45f, 0.85f)
                    bestColor = Color(android.graphics.Color.HSVToColor(hsv))
                }
            }
        }
    }
    if (bestScore >= 0f) return bestColor
    if (count == 0) return defaultMonochromeGlow
    val avgR = (rSum / count).toInt().coerceIn(85, 200)
    val avgG = (gSum / count).toInt().coerceIn(85, 200)
    val avgB = (bSum / count).toInt().coerceIn(85, 200)
    return Color(red = avgR, green = avgG, blue = avgB)
}

private suspend fun resolveAccentForUrl(context: Context, url: String): Color {
    if (url.isBlank()) return defaultMonochromeGlow
    synchronized(wrappedAccentCache) {
        wrappedAccentCache[url]?.let { return it }
    }
    val sampled = withContext(Dispatchers.IO) {
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(url)
                .size(96)
                .allowHardware(false)
                .build()
            val result = Coil.imageLoader(context).execute(request)
            val bmp = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (bmp != null) extractReadableAccentColor(bmp) else defaultMonochromeGlow
        }.getOrDefault(defaultMonochromeGlow)
    }
    synchronized(wrappedAccentCache) {
        wrappedAccentCache[url] = sampled
    }
    return sampled
}

private fun slideArtworkUrl(kind: WrappedSlideKind, report: WrappedReport): String {
    return when (kind) {
        WrappedSlideKind.TOP_SONG, WrappedSlideKind.TOP_5_SONGS ->
            report.topSongs.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
        WrappedSlideKind.TOP_ARTIST, WrappedSlideKind.TOP_ARTISTS ->
            report.topArtist?.artwork?.takeIf { it.isNotBlank() }
                ?: report.topArtists.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
        WrappedSlideKind.TOP_ALBUM ->
            report.topAlbum?.artwork?.takeIf { it.isNotBlank() }
                ?: report.topAlbums.firstOrNull { it.artwork.isNotBlank() }?.artwork.orEmpty()
        else ->
            report.topSongs.firstOrNull { it.artwork.isNotBlank() }?.artwork
                ?: report.topArtist?.artwork?.takeIf { it.isNotBlank() }
                ?: report.topAlbum?.artwork.orEmpty()
    }
}

@Composable
fun WrappedScreen(
    report: WrappedReport,
    onShareCard: () -> Unit,
    onClose: () -> Unit,
    onTrackClick: (String) -> Unit = {},
    onTrackDetailsClick: (String) -> Unit = onTrackClick,
    onArtistClick: (String, String) -> Unit = { _, _ -> },
    onAlbumClick: (String, String, String) -> Unit = { _, _, _ -> },
    onOpenAnalytics: () -> Unit = {},
    onShareSlide: (Int) -> Unit = { onShareCard() },
    onShareSlideCard: (Int, String) -> Unit = { idx, _ -> onShareSlide(idx) }
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current

    val animationsEnabled = remember(context) {
        val sysScale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f)
        }.getOrDefault(1.0f)
        sysScale > 0f && ValueAnimator.areAnimatorsEnabled()
    }

    val slides = remember(report) { buildWrappedSlides(report) }
    val pageCount = slides.size.coerceAtLeast(1)
    val pagerState = rememberPagerState(pageCount = { pageCount })
    val currentKind = slides.getOrElse(pagerState.currentPage) { WrappedSlideKind.INTRO }
    val activeArtUrl = remember(currentKind, report) { slideArtworkUrl(currentKind, report) }

    var rawAccent by remember { mutableStateOf(defaultMonochromeGlow) }
    LaunchedEffect(activeArtUrl) {
        rawAccent = resolveAccentForUrl(context, activeArtUrl)
    }

    val animatedAccent by if (animationsEnabled) {
        animateColorAsState(
            targetValue = rawAccent,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
            label = "wrappedAccent"
        )
    } else {
        remember(rawAccent) { mutableStateOf(rawAccent) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF161616),
                        Color(0xFF0E0E0E),
                        Color(0xFF070707)
                    )
                )
            )
    ) {
        // Subtle ambient glow halo anchored to current slide artwork
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            animatedAccent.copy(alpha = 0.24f),
                            animatedAccent.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        radius = 950f
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ANYFY WRAPPED ${report.year}",
                    style = FlinsTheme.typography.overline,
                    color = Color(0xFFD0D0D0)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (report.hasEnoughData) {
                        GlassIconButton(
                            onClick = { onShareSlideCard(pagerState.currentPage, currentKind.name) },
                            size = 38.dp
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "Share Slide", tint = Color(0xFFF0F0F0))
                        }
                    }
                    GlassIconButton(onClick = onClose, size = 38.dp) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color(0xFFF0F0F0))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (!report.hasEnoughData) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = "Your listening story is just getting started.",
                        subtitle = "Play at least 5 tracks for 5+ genuine minutes in ${report.year} to unlock your Wrapped deck (${report.totalPlays}/5 plays, ${report.totalMinutes}/5 min).",
                        icon = Icons.Default.AutoAwesome
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (i in slides.indices) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (i <= pagerState.currentPage) Color(0xFFF4F4F4) else Color(0xFF333333)
                                )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f)
                ) { page ->
                    val kind = slides[page]
                    val isCurrent = pagerState.currentPage == page
                    WrappedSlideCard(
                        kind = kind,
                        report = report,
                        accentColor = animatedAccent,
                        animationsEnabled = animationsEnabled && isCurrent,
                        onShareCard = onShareCard,
                        onShareThisSlide = { onShareSlideCard(page, kind.name) },
                        onTrackDetailsClick = onTrackDetailsClick,
                        onArtistClick = onArtistClick,
                        onAlbumClick = onAlbumClick,
                        onOpenAnalytics = onOpenAnalytics
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Swipe left or right • Slide ${pagerState.currentPage + 1} of ${slides.size}",
                    style = FlinsTheme.typography.metadata,
                    color = Color(0xFF9E9E9E),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}

@Composable
private fun animatedStatInt(target: Int, enabled: Boolean, label: String): Int {
    if (!enabled) return target
    val value by animateIntAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing),
        label = label
    )
    return value
}

@Composable
private fun WrappedSlideCard(
    kind: WrappedSlideKind,
    report: WrappedReport,
    accentColor: Color,
    animationsEnabled: Boolean,
    onShareCard: () -> Unit,
    onShareThisSlide: () -> Unit,
    onTrackDetailsClick: (String) -> Unit,
    onArtistClick: (String, String) -> Unit,
    onAlbumClick: (String, String, String) -> Unit,
    onOpenAnalytics: () -> Unit
) {
    val cardShape = RoundedCornerShape(28.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(cardShape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF212121),
                        Color(0xFF151515),
                        Color(0xFF101010)
                    )
                )
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.22f),
                        accentColor.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    radius = 720f
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(
                        accentColor.copy(alpha = 0.48f),
                        Color(0xFF343434)
                    )
                ),
                shape = cardShape
            )
            .padding(22.dp)
    ) {
        when (kind) {
            WrappedSlideKind.INTRO -> {
                val collageUrls = remember(report) {
                    (report.topSongs.map { it.artwork } + report.topAlbums.map { it.artwork })
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(4)
                }
                Column(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (collageUrls.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            collageUrls.forEach { artUrl ->
                                Box(
                                    modifier = Modifier
                                        .size(66.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFF282828))
                                        .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                ) {
                                    AsyncImage(
                                        model = artUrl,
                                        contentDescription = "Favorite release artwork",
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                            }
                        }
                    }
                    Text("YOUR YEAR IN SOUND", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    Text(
                        text = "${report.year}",
                        style = FlinsTheme.typography.hero.copy(fontSize = 58.sp, fontWeight = FontWeight.Black),
                        color = Color(0xFFF5F5F5)
                    )
                    Text(
                        text = "Built exclusively from your real Anyfy playback telemetry — no estimates, no filler.",
                        style = FlinsTheme.typography.body,
                        color = Color(0xFFD2D2D2)
                    )
                    if (report.dataStartLabel.isNotBlank()) {
                        Text(report.dataStartLabel, style = FlinsTheme.typography.metadata, color = Color(0xFFA0A0A0))
                    }
                }
            }

            WrappedSlideKind.TOTAL_TIME -> {
                val mins = animatedStatInt(report.totalMinutes, animationsEnabled, "wrappedTotalMins")
                val days = animatedStatInt(report.activeDays, animationsEnabled, "wrappedActiveDays")
                val hrs = mins / 60
                val remMins = mins % 60
                Column(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("TOTAL LISTENING TIME", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    Text(
                        text = "$mins minutes",
                        style = FlinsTheme.typography.hero.copy(fontSize = 44.sp, fontWeight = FontWeight.Black),
                        color = Color(0xFFF5F5F5)
                    )
                    Text(
                        text = if (hrs > 0) "${hrs}h ${remMins}m tuned across $days active days" else "$days active listening days",
                        style = FlinsTheme.typography.titleMedium,
                        color = Color(0xFFD6D6D6)
                    )
                    Text(
                        text = report.recordedSourceNote,
                        style = FlinsTheme.typography.metadata,
                        color = Color(0xFF9E9E9E)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Tap to inspect full listening analytics",
                        style = FlinsTheme.typography.label,
                        color = Color(0xFFE0E0E0),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenAnalytics)
                            .padding(vertical = 4.dp)
                    )
                }
            }

            WrappedSlideKind.SONGS_PLAYED -> {
                val plays = animatedStatInt(report.totalPlays, animationsEnabled, "wrappedTotalPlays")
                val unique = animatedStatInt(report.uniqueSongs, animationsEnabled, "wrappedUniqueSongs")
                val completion = animatedStatInt(report.completionRatePct, animationsEnabled, "wrappedCompletion")
                Column(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("SONGS PLAYED", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    Text(
                        text = "$plays streams",
                        style = FlinsTheme.typography.hero.copy(fontSize = 44.sp, fontWeight = FontWeight.Black),
                        color = Color(0xFFF5F5F5)
                    )
                    Text(
                        text = "$unique unique tracks • ${report.uniqueArtists} artists",
                        style = FlinsTheme.typography.titleMedium,
                        color = Color(0xFFD6D6D6)
                    )
                    Text(
                        text = "$completion% track completion rate",
                        style = FlinsTheme.typography.body,
                        color = Color(0xFFBBBBBB)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Tap to view Analytics",
                        style = FlinsTheme.typography.label,
                        color = Color(0xFFE0E0E0),
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenAnalytics)
                            .padding(vertical = 4.dp)
                    )
                }
            }

            WrappedSlideKind.TOP_SONG -> {
                val topSong = report.topSongs.firstOrNull()
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("#1 TOP SONG", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    if (topSong != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(216.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.radialGradient(
                                            listOf(accentColor.copy(alpha = 0.42f), Color.Transparent)
                                        )
                                    )
                            )
                            Box(
                                modifier = Modifier
                                    .size(180.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color(0xFF2B2B2B))
                                    .border(1.dp, accentColor.copy(alpha = 0.50f), RoundedCornerShape(22.dp))
                                    .clickable { onTrackDetailsClick(topSong.id) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (topSong.artwork.isNotBlank()) {
                                    AsyncImage(
                                        model = topSong.artwork,
                                        contentDescription = topSong.title,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color(0xFF9E9E9E), modifier = Modifier.size(56.dp))
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onTrackDetailsClick(topSong.id) }
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = topSong.title,
                                style = FlinsTheme.typography.title.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
                                color = Color(0xFFF5F5F5),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = topSong.subtitle,
                                style = FlinsTheme.typography.body,
                                color = Color(0xFFD0D0D0),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${topSong.plays} plays • ${formatMeasuredDuration(topSong.minutes, topSong.totalSeconds)}",
                                style = FlinsTheme.typography.metadata,
                                color = Color(0xFFAAAAAA)
                            )
                            Text("Tap artwork or title for song details", style = FlinsTheme.typography.label, color = Color(0xFFE0E0E0))
                        }
                    }
                }
            }

            WrappedSlideKind.TOP_ARTIST -> {
                val topArtist = report.topArtist
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("#1 TOP ARTIST", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    if (topArtist != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(204.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.radialGradient(
                                            listOf(accentColor.copy(alpha = 0.40f), Color.Transparent)
                                        )
                                    )
                            )
                            Box(
                                modifier = Modifier
                                    .size(168.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF2B2B2B))
                                    .border(1.5.dp, accentColor.copy(alpha = 0.55f), CircleShape)
                                    .clickable { onArtistClick(topArtist.title, topArtist.id) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (topArtist.artwork.isNotBlank()) {
                                    AsyncImage(
                                        model = topArtist.artwork,
                                        contentDescription = topArtist.title,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(Icons.Default.Person, contentDescription = topArtist.title, tint = Color(0xFF9E9E9E), modifier = Modifier.size(64.dp))
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onArtistClick(topArtist.title, topArtist.id) }
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = topArtist.title,
                                style = FlinsTheme.typography.title.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
                                color = Color(0xFFF5F5F5),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${topArtist.plays} plays • ${formatMeasuredDuration(topArtist.minutes, topArtist.totalSeconds)} • ${topArtist.subtitle}",
                                style = FlinsTheme.typography.bodyMedium,
                                color = Color(0xFFCCCCCC)
                            )
                            Text("Tap to open artist page", style = FlinsTheme.typography.label, color = Color(0xFFE0E0E0))
                        }
                    }
                }
            }

            WrappedSlideKind.TOP_ALBUM -> {
                val topAlbum = report.topAlbum
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text("#1 TOP ALBUM", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    if (topAlbum != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(210.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.radialGradient(
                                            listOf(accentColor.copy(alpha = 0.40f), Color.Transparent)
                                        )
                                    )
                            )
                            Box(
                                modifier = Modifier
                                    .size(176.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color(0xFF2B2B2B))
                                    .border(1.dp, accentColor.copy(alpha = 0.50f), RoundedCornerShape(20.dp))
                                    .clickable { onAlbumClick(topAlbum.title, topAlbum.subtitle, topAlbum.id) },
                                contentAlignment = Alignment.Center
                            ) {
                                if (topAlbum.artwork.isNotBlank()) {
                                    AsyncImage(
                                        model = topAlbum.artwork,
                                        contentDescription = topAlbum.title,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(Icons.Default.Album, contentDescription = null, tint = Color(0xFF9E9E9E), modifier = Modifier.size(56.dp))
                                }
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onAlbumClick(topAlbum.title, topAlbum.subtitle, topAlbum.id) }
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = topAlbum.title,
                                style = FlinsTheme.typography.title.copy(fontSize = 25.sp, fontWeight = FontWeight.Bold),
                                color = Color(0xFFF5F5F5),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = topAlbum.subtitle,
                                style = FlinsTheme.typography.body,
                                color = Color(0xFFD0D0D0)
                            )
                            Text(
                                text = "${topAlbum.plays} plays • ${formatMeasuredDuration(topAlbum.minutes, topAlbum.totalSeconds)}",
                                style = FlinsTheme.typography.metadata,
                                color = Color(0xFFAAAAAA)
                            )
                            Text("Tap to open album", style = FlinsTheme.typography.label, color = Color(0xFFE0E0E0))
                        }
                    }
                }
            }

            WrappedSlideKind.TOP_5_SONGS -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("TOP SONGS", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                Text("Tap any track to open its details", style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E))
                report.topSongs.take(5).forEachIndexed { idx, s ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1A1A1A).copy(alpha = 0.72f))
                            .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(12.dp))
                            .clickable { onTrackDetailsClick(s.id) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("#${idx + 1}", style = FlinsTheme.typography.label, color = Color(0xFFBDBDBD), modifier = Modifier.width(26.dp))
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF2B2B2B)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (s.artwork.isNotBlank()) {
                                AsyncImage(model = s.artwork, contentDescription = s.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            } else {
                                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color(0xFF888888), modifier = Modifier.size(18.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(s.title, style = FlinsTheme.typography.bodyMedium, color = Color(0xFFF0F0F0), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(s.subtitle, style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${s.plays}x", style = FlinsTheme.typography.label, color = Color(0xFFE0E0E0))
                            Text(formatMeasuredDuration(s.minutes, s.totalSeconds), style = FlinsTheme.typography.metadata, color = Color(0xFF8E8E8E))
                        }
                    }
                }
            }

            WrappedSlideKind.TOP_ARTISTS -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("TOP ARTISTS", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                Text("Tap an artist to explore their catalog", style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E))
                report.topArtists.take(5).forEachIndexed { idx, a ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1A1A1A).copy(alpha = 0.72f))
                            .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(12.dp))
                            .clickable { onArtistClick(a.title, a.id) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("#${idx + 1}", style = FlinsTheme.typography.label, color = Color(0xFFBDBDBD), modifier = Modifier.width(26.dp))
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF2A2A2A)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (a.artwork.isNotBlank()) {
                                AsyncImage(model = a.artwork, contentDescription = a.title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            } else {
                                Icon(Icons.Default.Person, contentDescription = a.title, tint = Color(0xFF9E9E9E), modifier = Modifier.size(22.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(a.title, style = FlinsTheme.typography.bodyMedium, color = Color(0xFFF0F0F0), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.subtitle, style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${a.plays}x", style = FlinsTheme.typography.label, color = Color(0xFFE0E0E0))
                            Text(formatMeasuredDuration(a.minutes, a.totalSeconds), style = FlinsTheme.typography.metadata, color = Color(0xFF8E8E8E))
                        }
                    }
                }
            }

            WrappedSlideKind.ACTIVE_DAY -> {
                val streak = animatedStatInt(report.longestStreakDays, animationsEnabled, "wrappedLongestStreak")
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .clickable(onClick = onOpenAnalytics),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("MOST ACTIVE RHYTHM", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    Text(
                        text = report.mostActiveDayLabel,
                        style = FlinsTheme.typography.hero.copy(fontSize = 40.sp, fontWeight = FontWeight.Black),
                        color = Color(0xFFF5F5F5)
                    )
                    if (report.peakDayDateLabel != "N/A") {
                        Text(
                            text = "Peak session day: ${report.peakDayDateLabel}",
                            style = FlinsTheme.typography.titleMedium,
                            color = Color(0xFFD6D6D6)
                        )
                    }
                    Text(
                        text = "Longest streak: $streak days • ${report.activeDays} active days in ${report.year}",
                        style = FlinsTheme.typography.body,
                        color = Color(0xFFBBBBBB)
                    )
                    Text("Tap to open detailed day-by-day stats", style = FlinsTheme.typography.label, color = Color(0xFFE0E0E0))
                }
            }

            WrappedSlideKind.HABITS -> Column(
                modifier = Modifier.align(Alignment.CenterStart),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("LISTENING HABITS & PERSONA", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                Text(
                    text = report.personaTitle,
                    style = FlinsTheme.typography.hero.copy(fontSize = 36.sp, fontWeight = FontWeight.Bold),
                    color = Color(0xFFF5F5F5)
                )
                Text(report.personaDescription, style = FlinsTheme.typography.body, color = Color(0xFFD2D2D2))
                Text(
                    text = "Peak window: ${report.peakHourLabel}",
                    style = FlinsTheme.typography.titleMedium,
                    color = Color(0xFFE5E5E5)
                )
                Text(
                    text = "${report.newDiscoveriesCount} first-heard discoveries • ${report.replayedTracksCount} tracks on repeat",
                    style = FlinsTheme.typography.metadata,
                    color = Color(0xFFA8A8A8)
                )
            }

            WrappedSlideKind.MONTHLY_TIMELINE -> {
                val maxMonthMin = report.monthlyMinutes.maxOfOrNull { it.minutes }?.coerceAtLeast(1) ?: 1
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(onClick = onOpenAnalytics),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("MONTHLY TIMELINE", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                        Text(
                            text = "${report.year} Cadence",
                            style = FlinsTheme.typography.title.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
                            color = Color(0xFFF5F5F5)
                        )
                        Text(
                            text = "Tap bars to jump to full Analytics charts",
                            style = FlinsTheme.typography.metadata,
                            color = Color(0xFF9E9E9E)
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        report.monthlyMinutes.forEach { m ->
                            val frac = if (m.minutes > 0) (m.minutes.toFloat() / maxMonthMin).coerceIn(0.08f, 1f) else 0.04f
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom
                            ) {
                                if (m.minutes > 0) {
                                    Text("${m.minutes}", style = FlinsTheme.typography.metadata, color = Color(0xFFBDBDBD))
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height((145f * frac).dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(
                                            if (m.minutes > 0) accentColor.copy(alpha = 0.85f) else Color(0xFF282828)
                                        )
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(m.monthShort.take(1), style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E))
                            }
                        }
                    }
                    Text(report.dataStartLabel, style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E))
                }
            }

            WrappedSlideKind.SUMMARY -> {
                val heroArt = slideArtworkUrl(WrappedSlideKind.SUMMARY, report)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("${report.year} SUMMARY CARD", style = FlinsTheme.typography.overline, color = Color(0xFFBDBDBD))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (heroArt.isNotBlank()) {
                            AsyncImage(
                                model = heroArt,
                                contentDescription = "Wrapped hero cover",
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF2A2A2A)),
                                contentScale = ContentScale.Crop
                            )
                        }
                        Column {
                            Text(
                                text = "${report.totalMinutes} min • ${report.totalPlays} plays",
                                style = FlinsTheme.typography.title.copy(fontWeight = FontWeight.Bold),
                                color = Color(0xFFF5F5F5)
                            )
                            Text(
                                text = "${report.activeDays} active days • ${report.longestStreakDays}d streak",
                                style = FlinsTheme.typography.metadata,
                                color = Color(0xFFBBBBBB)
                            )
                        }
                    }
                    report.topArtist?.let { artist ->
                        Text(
                            text = "Top Artist: ${artist.title} (${artist.plays} plays)",
                            style = FlinsTheme.typography.body,
                            color = Color(0xFFE0E0E0),
                            modifier = Modifier.clickable { onArtistClick(artist.title, artist.id) }
                        )
                    }
                    report.topSongs.firstOrNull()?.let { song ->
                        Text(
                            text = "Top Track: ${song.title} (${song.plays} plays)",
                            style = FlinsTheme.typography.body,
                            color = Color(0xFFE0E0E0),
                            modifier = Modifier.clickable { onTrackDetailsClick(song.id) }
                        )
                    }
                    report.topAlbum?.let { album ->
                        Text(
                            text = "Top Album: ${album.title}",
                            style = FlinsTheme.typography.body,
                            color = Color(0xFFD8D8D8),
                            modifier = Modifier.clickable { onAlbumClick(album.title, album.subtitle, album.id) }
                        )
                    }
                    Text(
                        text = "${report.personaTitle} • Peak ${report.peakHourLabel} (${report.mostActiveDayLabel})",
                        style = FlinsTheme.typography.bodyMedium,
                        color = Color(0xFFCCCCCC)
                    )
                    if (report.dataStartLabel.isNotBlank()) {
                        Text(report.dataStartLabel, style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E))
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(
                            onClick = onShareCard,
                            variant = GlassButtonVariant.PRIMARY,
                            testTag = "wrapped_share_button",
                            modifier = Modifier
                                .weight(1f)
                                .semantics { contentDescription = "Share Full Wrapped Summary Card" }
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Share Wrapped", style = FlinsTheme.typography.button, color = Color.Black)
                        }
                        GlassButton(
                            onClick = onShareThisSlide,
                            variant = GlassButtonVariant.SECONDARY,
                            modifier = Modifier.semantics { contentDescription = "Share This Slide" }
                        ) {
                            Text("Share Slide", style = FlinsTheme.typography.button, color = Color(0xFFF0F0F0))
                        }
                    }
                }
            }
        }
    }
}
