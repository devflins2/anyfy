package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.service.onboarding.OnboardingCatalog
import com.example.service.onboarding.OnboardingChapter
import com.example.service.onboarding.OnboardingChapterId
import com.example.service.onboarding.SettingGuideTopic
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsTheme
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/**
 * Lightweight 6-second first-time welcome animation ("Your Music. Your World.")
 * featuring Anyfy logo reveal, subtle monochrome glow, gentle waveform animation,
 * and immediate skip / start actions. Never interrupts active audio playback.
 */
@Composable
fun OnboardingWelcomeOverlay(
    onStartTour: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
    autoAdvanceMs: Long = 6000L
) {
    val contentAlpha = remember { Animatable(0f) }
    val logoScale = remember { Animatable(0.84f) }
    var elapsedProgress by remember { mutableFloatStateOf(0f) }

    val infiniteTransition = rememberInfiniteTransition(label = "welcomeWave")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )
    val glowPulse by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowPulse"
    )

    LaunchedEffect(Unit) {
        contentAlpha.animateTo(1f, animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(Unit) {
        logoScale.animateTo(1f, animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(autoAdvanceMs) {
        val stepMs = 100L
        var elapsed = 0L
        while (elapsed < autoAdvanceMs) {
            delay(stepMs)
            elapsed += stepMs
            elapsedProgress = (elapsed.toFloat() / autoAdvanceMs.toFloat()).coerceIn(0f, 1f)
        }
        onStartTour()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(90f)
            .background(Color(0xFF101010).copy(alpha = 0.96f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .alpha(contentAlpha.value)
            .testTag("onboarding_welcome_overlay")
    ) {
        // Skip Immediately button at top-right
        TextButton(
            onClick = onSkip,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .testTag("onboarding_welcome_skip")
        ) {
            Text(
                text = "Skip",
                style = FlinsTheme.typography.button,
                color = Color(0xFFBDBDBD)
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Subtle monochrome radial glow + Anyfy logo reveal
            Box(
                modifier = Modifier.size(164.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(160.dp)
                        .scale(glowPulse)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF3E3E3E).copy(alpha = 0.55f),
                                    Color(0xFF222222).copy(alpha = 0.25f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .size(92.dp)
                        .scale(logoScale.value)
                        .clip(RoundedCornerShape(24.dp))
                        .border(1.dp, Color(0xFF444444), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.anyfy_logo),
                        contentDescription = "Anyfy Logo",
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Simple monochrome audio waveform bars
            Canvas(
                modifier = Modifier
                    .width(156.dp)
                    .height(32.dp)
                    .testTag("onboarding_welcome_waveform")
            ) {
                val barCount = 13
                val totalW = size.width
                val barW = 4.dp.toPx()
                val gap = (totalW - barCount * barW) / (barCount - 1)
                val maxH = size.height
                for (i in 0 until barCount) {
                    val centerFactor = 1f - abs(i - barCount / 2) / (barCount / 2f) * 0.55f
                    val osc = (0.45f + 0.55f * ((sin(wavePhase + i * 0.55f) + 1f) * 0.5f))
                    val barH = (maxH * centerFactor * osc).coerceAtLeast(4.dp.toPx())
                    val x = i * (barW + gap)
                    val y = (maxH - barH) / 2f
                    val shade = if (i % 2 == 0) Color(0xFFE0E0E0) else Color(0xFF8C8C8C)
                    drawRoundRect(
                        color = shade.copy(alpha = 0.85f),
                        topLeft = Offset(x, y),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "ANYFY",
                style = FlinsTheme.typography.overline,
                color = Color(0xFF9E9E9E),
                letterSpacing = 3.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = OnboardingCatalog.WELCOME_TAGLINE,
                style = FlinsTheme.typography.hero.copy(fontSize = 28.sp),
                color = Color(0xFFF5F5F5),
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("onboarding_welcome_tagline")
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Direct audio streaming, precision DSP, listening rooms, and genuine insights.",
                style = FlinsTheme.typography.bodyMedium,
                color = Color(0xFFBDBDBD),
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            LinearProgressIndicator(
                progress = { elapsedProgress },
                modifier = Modifier
                    .width(120.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = Color(0xFFE0E0E0),
                trackColor = Color(0xFF282828)
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassButton(
                onClick = onStartTour,
                variant = GlassButtonVariant.PRIMARY,
                modifier = Modifier.fillMaxWidth(),
                testTag = "onboarding_welcome_start"
            ) {
                Text(
                    text = "Explore Features",
                    style = FlinsTheme.typography.button,
                    color = FlinsDarkBg
                )
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = FlinsDarkBg,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Interactive 8-chapter onboarding card overlay. Allows stepping cleanly through every implemented
 * chapter, selecting specific features inside each chapter for expanded tooltips, skipping any
 * chapter, and completing without interrupting audio playback.
 */
@Composable
fun OnboardingTourOverlay(
    chapters: List<OnboardingChapter>,
    currentIndex: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safeIndex = currentIndex.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
    val chapter = chapters.getOrNull(safeIndex) ?: return
    var selectedBulletIndex by remember(chapter.id) { mutableIntStateOf(0) }
    val scrollState = rememberScrollState()

    val isFirst = safeIndex == 0
    val isLast = safeIndex >= chapters.size - 1
    val progress = (safeIndex + 1).toFloat() / chapters.size.toFloat().coerceAtLeast(1f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(85f)
            .background(Color.Black.copy(alpha = 0.62f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .testTag("onboarding_tour_overlay"),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = chapter,
            transitionSpec = {
                (fadeIn(tween(220)) + scaleIn(initialScale = 0.97f, animationSpec = tween(220))) togetherWith
                    (fadeOut(tween(150)) + scaleOut(targetScale = 0.98f, animationSpec = tween(150)))
            },
            label = "chapterTransition"
        ) { activeChapter ->
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp),
                shape = RoundedCornerShape(24.dp),
                backgroundColor = Color(0xFF171717),
                borderColor = Color(0xFF3E3E3E)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                ) {
                    // Top Progress + Chapter Pill + Skip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF282828))
                                    .border(1.dp, Color(0xFF3E3E3E), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = chapterIcon(activeChapter.id),
                                    contentDescription = null,
                                    tint = Color(0xFFF0F0F0),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "CHAPTER ${activeChapter.number} OF ${chapters.size}",
                                    style = FlinsTheme.typography.overline,
                                    color = Color(0xFF9E9E9E)
                                )
                                Text(
                                    text = activeChapter.title,
                                    style = FlinsTheme.typography.title,
                                    color = Color(0xFFF5F5F5)
                                )
                            }
                        }

                        TextButton(
                            onClick = onSkip,
                            modifier = Modifier.testTag("onboarding_tour_skip")
                        ) {
                            Text(
                                text = "Skip",
                                style = FlinsTheme.typography.label,
                                color = Color(0xFFBDBDBD)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = Color(0xFFF0F0F0),
                        trackColor = Color(0xFF2B2B2B)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = activeChapter.subtitle,
                        style = FlinsTheme.typography.overline,
                        color = Color(0xFFBDBDBD)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = activeChapter.summary,
                        style = FlinsTheme.typography.bodyMedium,
                        color = Color(0xFFD6D6D6)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Interactive Feature Highlights (scrollable for compact displays)
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(scrollState)
                            .testTag("onboarding_chapter_features"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activeChapter.features.forEachIndexed { idx, bullet ->
                            val expanded = idx == selectedBulletIndex
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (expanded) Color(0xFF242424) else Color(0xFF1D1D1D))
                                    .border(
                                        1.dp,
                                        if (expanded) Color(0xFF525252) else Color(0xFF2C2C2C),
                                        RoundedCornerShape(14.dp)
                                    )
                                    .clickable { selectedBulletIndex = idx }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = bullet.name,
                                        style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (expanded) Color(0xFFF5F5F5) else Color(0xFFD0D0D0),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (expanded) "Active" else "Tap",
                                        style = FlinsTheme.typography.caption,
                                        color = if (expanded) Color(0xFFE0E0E0) else Color(0xFF7D7D7D)
                                    )
                                }
                                AnimatedVisibility(visible = expanded) {
                                    Text(
                                        text = bullet.description,
                                        style = FlinsTheme.typography.metadata,
                                        color = Color(0xFFBDBDBD),
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Footer Navigation Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isFirst) {
                            GlassButton(
                                onClick = onPrevious,
                                variant = GlassButtonVariant.SECONDARY,
                                modifier = Modifier.weight(1f),
                                testTag = "onboarding_tour_back"
                            ) {
                                Text(
                                    text = "Back",
                                    style = FlinsTheme.typography.button,
                                    color = Color(0xFFE0E0E0)
                                )
                            }
                        }
                        GlassButton(
                            onClick = { if (isLast) onFinish() else onNext() },
                            variant = GlassButtonVariant.PRIMARY,
                            modifier = Modifier.weight(1.4f),
                            testTag = "onboarding_tour_next"
                        ) {
                            Text(
                                text = if (isLast) "Finish Tour" else "Next Chapter",
                                style = FlinsTheme.typography.button,
                                color = FlinsDarkBg
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable dismissible contextual tooltip shown once per Setting section / submenu.
 * Never alters any preference automatically.
 */
@Composable
fun ContextualSettingTipBanner(
    settingKey: String,
    title: String,
    explanation: String,
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(150))
    ) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF222222))
                .border(1.dp, Color(0xFF454545), RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("setting_tip_banner_$settingKey"),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = Color(0xFFE0E0E0),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(16.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = FlinsTheme.typography.caption.copy(fontWeight = FontWeight.Bold),
                    color = Color(0xFFF5F5F5)
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = explanation,
                    style = FlinsTheme.typography.metadata,
                    color = Color(0xFFC8C8C8)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            TextButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.testTag("dismiss_setting_tip_$settingKey")
            ) {
                Text(
                    text = "Got it",
                    style = FlinsTheme.typography.caption.copy(fontWeight = FontWeight.Bold),
                    color = Color(0xFFF0F0F0)
                )
            }
        }
    }
}

/**
 * Feature & Settings Guide sheet accessible anytime from Settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeatureGuideSheet(
    chapters: List<OnboardingChapter>,
    settingsTopics: List<SettingGuideTopic>,
    completedChapterIds: Set<String>,
    onStartChapter: (Int) -> Unit,
    onReplayFullTour: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF151515),
        contentColor = Color(0xFFF0F0F0),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .testTag("feature_guide_sheet_list"),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "FEATURE GUIDE",
                            style = FlinsTheme.typography.overline,
                            color = Color(0xFF9E9E9E)
                        )
                        Text(
                            text = "How Anyfy Works",
                            style = FlinsTheme.typography.title,
                            color = Color(0xFFF5F5F5)
                        )
                    }
                    GlassIconButton(
                        onClick = onDismiss,
                        size = 36.dp,
                        testTag = "feature_guide_close"
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close guide",
                            tint = Color(0xFFE0E0E0),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                GlassButton(
                    onClick = {
                        onDismiss()
                        onReplayFullTour()
                    },
                    variant = GlassButtonVariant.PRIMARY,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "feature_guide_replay_all"
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = FlinsDarkBg,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Replay Welcome & Full Tour",
                        style = FlinsTheme.typography.button,
                        color = FlinsDarkBg
                    )
                }
            }

            item {
                Text(
                    text = "APP CHAPTERS",
                    style = FlinsTheme.typography.overline,
                    color = Color(0xFF9E9E9E),
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            itemsIndexed(chapters, key = { _, ch -> ch.id }) { index, chapter ->
                val isDone = completedChapterIds.contains(chapter.id)
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    backgroundColor = Color(0xFF1F1F1F),
                    borderColor = Color(0xFF333333),
                    onClick = {
                        onDismiss()
                        onStartChapter(index)
                    },
                    testTag = "guide_chapter_${chapter.id}"
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF2B2B2B)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = chapterIcon(chapter.id),
                                contentDescription = null,
                                tint = Color(0xFFE0E0E0),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${chapter.number}. ${chapter.title}",
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color(0xFFF5F5F5),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isDone) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Completed",
                                        style = FlinsTheme.typography.caption,
                                        color = Color(0xFFA0A0A0)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = chapter.summary,
                                style = FlinsTheme.typography.metadata,
                                color = Color(0xFFBDBDBD),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Open chapter",
                            tint = Color(0xFF9E9E9E),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            item {
                Text(
                    text = "SETTINGS REFERENCE",
                    style = FlinsTheme.typography.overline,
                    color = Color(0xFF9E9E9E),
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            itemsIndexed(settingsTopics, key = { _, t -> t.key }) { _, topic ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF1B1B1B))
                        .border(1.dp, Color(0xFF2D2D2D), RoundedCornerShape(16.dp))
                        .padding(14.dp)
                        .testTag("guide_setting_topic_${topic.key}")
                ) {
                    Text(
                        text = topic.sectionName,
                        style = FlinsTheme.typography.overline,
                        color = Color(0xFF8E8E8E)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = topic.title,
                        style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFFF5F5F5)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = topic.summary,
                        style = FlinsTheme.typography.metadata,
                        color = Color(0xFFD0D0D0)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = topic.choicesExplanation,
                        style = FlinsTheme.typography.caption,
                        color = Color(0xFF9E9E9E)
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

private fun chapterIcon(chapterId: String) = when (chapterId) {
    OnboardingChapterId.WELCOME.id -> Icons.Default.AutoAwesome
    OnboardingChapterId.HOME_DISCOVERY.id -> Icons.Default.Explore
    OnboardingChapterId.PLAYER_QUEUE.id -> Icons.Default.PlayCircle
    OnboardingChapterId.LIBRARY_PLAYLISTS.id -> Icons.Default.LibraryMusic
    OnboardingChapterId.AUDIO_EQUALIZER.id -> Icons.Default.GraphicEq
    OnboardingChapterId.TOGETHER.id -> Icons.Default.Group
    OnboardingChapterId.ANALYTICS_WRAPPED.id -> Icons.Default.Analytics
    OnboardingChapterId.SETTINGS_ADVANCED.id -> Icons.Default.Settings
    else -> Icons.Default.MusicNote
}
