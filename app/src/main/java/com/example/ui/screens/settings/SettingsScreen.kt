package com.example.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.UserEntity
import com.example.model.VisualQuality
import com.example.service.simpmusic.StreamQualityPreference
import com.example.service.simpmusic.StreamQualityPrefs
import com.example.ui.components.GlassButton
import com.example.ui.components.GlassButtonVariant
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassIconButton
import com.example.ui.theme.FlinsCyan
import com.example.ui.theme.FlinsDarkBg
import com.example.ui.theme.FlinsEmerald
import com.example.ui.theme.FlinsError
import com.example.ui.theme.FlinsTheme
import com.example.ui.theme.FlinsViolet

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    userProfile: UserEntity,
    userEmail: String? = null,
    isAdmin: Boolean = false,
    onBack: () -> Unit,
    onEditNameClick: () -> Unit,
    onVisualQualityChange: (VisualQuality) -> Unit,
    onThemeModeChange: (String) -> Unit,
    onClearCacheClick: () -> Unit,
    onSignOutClick: () -> Unit,
    onOpenAdminDashboard: () -> Unit = {},
    ytAccounts: List<com.example.service.integrations.ytmusic.YtAccount> = emptyList(),
    activeYtAccount: com.example.service.integrations.ytmusic.YtAccount? = null,
    isSyncingYtLibrary: Boolean = false,
    onAddYouTubeAccount: ((cookie: String, onFinished: (Boolean, String) -> Unit) -> Unit)? = null,
    onSwitchYouTubeAccount: ((String) -> Unit)? = null,
    onRemoveYouTubeAccount: ((String) -> Unit)? = null,
    onSyncYouTubeLibrary: (() -> Unit)? = null,
    isSponsorBlockEnabled: Boolean = true,
    onToggleSponsorBlock: ((Boolean) -> Unit)? = null,
    onOpenEqualizer: (() -> Unit)? = null,
    onCheckForUpdates: (() -> Unit)? = null,
    seenSettingTips: Set<String> = emptySet(),
    onDismissSettingTip: ((String) -> Unit)? = null,
    onOpenFeatureGuide: (() -> Unit)? = null,
    onReplayOnboarding: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showSignOutDialog by remember { mutableStateOf(false) }
    var showYouTubeLoginSheet by remember { mutableStateOf(false) }
    var showAccountSwitchDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showWhatsNewDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var cacheClearedBanner by remember { mutableStateOf(false) }
    var activeTipKey by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val settingTopicsByKey = remember(isAdmin) {
        com.example.service.onboarding.OnboardingCatalog.buildSettingsTopics(isAdmin).associateBy { it.key }
    }
    val maybeTriggerFirstTimeTip: (String) -> Unit = { key ->
        if (onDismissSettingTip != null && !seenSettingTips.contains(key) && settingTopicsByKey.containsKey(key)) {
            activeTipKey = key
        }
    }
    val toggleSectionTip: (String) -> Unit = { key ->
        if (activeTipKey == key) {
            activeTipKey = null
            onDismissSettingTip?.invoke(key)
        } else if (settingTopicsByKey.containsKey(key)) {
            activeTipKey = key
        }
    }

    if (showLogsDialog) AppLogsViewerDialog(onDismiss = { showLogsDialog = false })
    if (showWhatsNewDialog) WhatsNewDialog(onDismiss = { showWhatsNewDialog = false })
    if (showLicensesDialog) OpenSourceLicensesDialog(onDismiss = { showLicensesDialog = false })

    val currentQuality = remember(userProfile.visualQuality) {
        try {
            VisualQuality.valueOf(userProfile.visualQuality)
        } catch (_: Exception) {
            VisualQuality.BALANCED
        }
    }
    androidx.compose.runtime.LaunchedEffect(context) {
        StreamQualityPrefs.bindContext(context)
    }
    val currentStreamQuality by StreamQualityPrefs.quality.collectAsState()

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            title = {
                Text(
                    text = "Sign Out",
                    style = FlinsTheme.typography.title,
                    color = FlinsTheme.colors.textPrimary
                )
            },
            text = {
                Text(
                    text = "Are you sure you want to sign out of Anyfy?",
                    style = FlinsTheme.typography.bodyMedium,
                    color = FlinsTheme.colors.textSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSignOutDialog = false
                        onSignOutClick()
                    }
                ) {
                    Text("Sign Out", color = FlinsError, style = FlinsTheme.typography.button)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutDialog = false }) {
                    Text("Cancel", color = FlinsTheme.colors.textSecondary, style = FlinsTheme.typography.button)
                }
            },
            containerColor = FlinsDarkBg,
            shape = RoundedCornerShape(24.dp)
        )
    }

    if (showYouTubeLoginSheet) {
        com.example.ui.components.YouTubeLoginSheet(
            onDismiss = { showYouTubeLoginSheet = false },
            onCookieCaptured = { cookie, onFinished ->
                onAddYouTubeAccount?.invoke(cookie, onFinished)
            }
        )
    }

    if (showAccountSwitchDialog && ytAccounts.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showAccountSwitchDialog = false },
            title = {
                Text("Switch YouTube Music Account", style = FlinsTheme.typography.title, color = Color(0xFFF0F0F0))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ytAccounts.forEach { acc ->
                        val isSelected = acc.id == activeYtAccount?.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) Color(0xFF333333) else Color(0xFF1E1E22))
                                .clickable {
                                    onSwitchYouTubeAccount?.invoke(acc.id)
                                    showAccountSwitchDialog = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(acc.name, style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFFF0F0F0))
                                Text(acc.email.ifBlank { "Channel" }, style = FlinsTheme.typography.metadata, color = Color(0xFF9E9E9E))
                            }
                            if (isSelected) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = FlinsCyan, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showAccountSwitchDialog = false
                    showYouTubeLoginSheet = true
                }) {
                    Text("Add Account", color = Color(0xFFE0E0E0), style = FlinsTheme.typography.button)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAccountSwitchDialog = false }) {
                    Text("Cancel", color = FlinsTheme.colors.textSecondary, style = FlinsTheme.typography.button)
                }
            },
            containerColor = Color(0xFF141416),
            shape = RoundedCornerShape(24.dp)
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_lazy_column")
            .statusBarsPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)
    ) {
        // Top Bar
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    onClick = onBack,
                    size = 44.dp,
                    testTag = "settings_back_button"
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = FlinsTheme.colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(
                        text = "PREFERENCES",
                        style = FlinsTheme.typography.overline,
                        color = FlinsCyan
                    )
                    Text(
                        text = "Settings",
                        style = FlinsTheme.typography.hero,
                        color = FlinsTheme.colors.textPrimary
                    )
                }
            }
        }

        // Cache Cleared Feedback Banner
        item {
            AnimatedVisibility(
                visible = cacheClearedBanner,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(FlinsEmerald.copy(alpha = 0.16f))
                        .border(1.dp, FlinsEmerald.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = FlinsEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Stream cache & temporary memory cleared.",
                            style = FlinsTheme.typography.bodyMedium,
                            color = FlinsEmerald
                        )
                    }
                }
            }
        }

        // 1. Account Section
        item {
            SettingsSectionHeaderRow(
                title = "ACCOUNT",
                settingKey = "account",
                onHelpClick = { toggleSectionTip("account") }
            )
            settingTopicsByKey["account"]?.let { topic ->
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = topic.key,
                    title = topic.title,
                    explanation = "${topic.summary} ${topic.choicesExplanation}",
                    visible = activeTipKey == topic.key,
                    onDismiss = {
                        activeTipKey = null
                        onDismissSettingTip?.invoke(topic.key)
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // User Avatar
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(listOf(Color(0xFF454545), Color(0xFF282828)))
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = userProfile.name.take(1).uppercase(),
                                style = FlinsTheme.typography.title.copy(fontSize = 22.sp),
                                color = Color.White,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = userProfile.name,
                                style = FlinsTheme.typography.title,
                                color = FlinsTheme.colors.textPrimary
                            )
                            Text(
                                text = userEmail ?: "Google Account",
                                style = FlinsTheme.typography.bodyMedium,
                                color = FlinsTheme.colors.textSecondary
                            )
                        }
                        GlassIconButton(
                            onClick = {
                                maybeTriggerFirstTimeTip("account")
                                onEditNameClick()
                            },
                            size = 38.dp,
                            testTag = "settings_edit_name_button"
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit name",
                                tint = Color(0xFFC0C0C0),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Sign Out Button
                    GlassButton(
                        onClick = { showSignOutDialog = true },
                        variant = GlassButtonVariant.SECONDARY,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "settings_sign_out_button"
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = null,
                            tint = FlinsError,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Sign Out",
                            style = FlinsTheme.typography.button,
                            color = FlinsError
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }

        // 1.5. YouTube Music Integration (SimpMusic Engine)
        item(key = "settings_youtube_music_integration") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "YOUTUBE MUSIC INTEGRATION",
                    style = FlinsTheme.typography.overline,
                    color = FlinsTheme.colors.textMuted
                )
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable { toggleSectionTip("youtube_music") }
                        .testTag("setting_help_youtube_music"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.HelpOutline,
                        contentDescription = "Explain YOUTUBE MUSIC INTEGRATION",
                        tint = Color(0xFF8C8C8C),
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            settingTopicsByKey["youtube_music"]?.let { topic ->
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = topic.key,
                    title = topic.title,
                    explanation = "${topic.summary} ${topic.choicesExplanation}",
                    visible = activeTipKey == topic.key,
                    onDismiss = {
                        activeTipKey = null
                        onDismissSettingTip?.invoke(topic.key)
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF282828)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!activeYtAccount?.avatarUrl.isNullOrBlank()) {
                                coil.compose.AsyncImage(
                                    model = activeYtAccount?.avatarUrl,
                                    contentDescription = "Avatar",
                                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = if (activeYtAccount != null) FlinsCyan else Color(0xFF888888),
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeYtAccount?.name ?: "Not Connected",
                                style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FlinsTheme.colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (activeYtAccount != null) {
                                    activeYtAccount.email.ifBlank { "YouTube Music Session Active" }
                                } else {
                                    "Connect to stream private tracks & sync your library"
                                },
                                style = FlinsTheme.typography.metadata,
                                color = FlinsTheme.colors.textSecondary
                            )
                        }

                        if (activeYtAccount != null) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF4CAF50))
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (activeYtAccount != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassButton(
                                onClick = {
                                    maybeTriggerFirstTimeTip("youtube_music")
                                    onSyncYouTubeLibrary?.invoke()
                                },
                                modifier = Modifier.weight(1f),
                                variant = GlassButtonVariant.PRIMARY
                            ) {
                                if (isSyncingYtLibrary) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        color = FlinsDarkBg,
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Syncing...", style = FlinsTheme.typography.button, color = FlinsDarkBg)
                                } else {
                                    Text("Sync Library", style = FlinsTheme.typography.button, color = FlinsDarkBg)
                                }
                            }

                            if (ytAccounts.size > 1) {
                                GlassButton(
                                    onClick = { showAccountSwitchDialog = true },
                                    modifier = Modifier.weight(1f),
                                    variant = GlassButtonVariant.SECONDARY
                                ) {
                                    Text("Switch (${ytAccounts.size})", style = FlinsTheme.typography.button, color = FlinsTheme.colors.textPrimary)
                                }
                            }

                            GlassButton(
                                onClick = { onRemoveYouTubeAccount?.invoke(activeYtAccount.id) },
                                modifier = Modifier.weight(0.8f),
                                variant = GlassButtonVariant.SECONDARY
                            ) {
                                Text("Disconnect", style = FlinsTheme.typography.button, color = FlinsError)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GlassButton(
                                onClick = { showYouTubeLoginSheet = true },
                                modifier = Modifier.fillMaxWidth(),
                                variant = GlassButtonVariant.PRIMARY
                            ) {
                                Text("Sign In (Web)", style = FlinsTheme.typography.button, color = FlinsDarkBg)
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }

        // 2. Together Listening Server Admin Console (Admin Only)
        if (isAdmin) {
            item {
                SettingsSectionHeaderRow(
                    title = "ADMINISTRATION",
                    settingKey = "administration",
                    onHelpClick = { toggleSectionTip("administration") }
                )
                settingTopicsByKey["administration"]?.let { topic ->
                    com.example.ui.components.ContextualSettingTipBanner(
                        settingKey = topic.key,
                        title = topic.title,
                        explanation = "${topic.summary} ${topic.choicesExplanation}",
                        visible = activeTipKey == topic.key,
                        onDismiss = {
                            activeTipKey = null
                            onDismissSettingTip?.invoke(topic.key)
                        },
                        modifier = Modifier.padding(bottom = 10.dp)
                    )
                }
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    backgroundColor = Color(0xFF1F1F1F),
                    borderColor = Color(0xFF3A3A3A)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF2B2B2B)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = Color(0xFFE0E0E0),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Together Servers Console",
                                style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FlinsTheme.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "Manage live Socket.IO cluster endpoints, failovers & active routing",
                                style = FlinsTheme.typography.metadata,
                                color = FlinsTheme.colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        GlassButton(
                            onClick = onOpenAdminDashboard,
                            variant = GlassButtonVariant.PRIMARY,
                            modifier = Modifier.height(40.dp),
                            testTag = "settings_admin_dashboard_button"
                        ) {
                            Text(
                                text = "Manage",
                                style = FlinsTheme.typography.button,
                                color = FlinsDarkBg,
                                maxLines = 1
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(22.dp))
            }
        }

        // 3. Visual Environment (Dynamic Backdrop Quality)
        item {
            SettingsSectionHeaderRow(
                title = "VISUAL ENVIRONMENT",
                settingKey = "visual_environment",
                onHelpClick = { toggleSectionTip("visual_environment") }
            )
            settingTopicsByKey["visual_environment"]?.let { topic ->
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = topic.key,
                    title = topic.title,
                    explanation = "${topic.summary} ${topic.choicesExplanation}",
                    visible = activeTipKey == topic.key,
                    onDismiss = {
                        activeTipKey = null
                        onDismissSettingTip?.invoke(topic.key)
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF282828)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = Color(0xFFE0E0E0),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Dynamic Backdrop Quality",
                                style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FlinsTheme.colors.textPrimary
                            )
                            Text(
                                text = "Controls GPU fluid canvas complexity & blur load",
                                style = FlinsTheme.typography.metadata,
                                color = FlinsTheme.colors.textSecondary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val useSingleRow = maxWidth >= 430.dp
                        val qualities = VisualQuality.entries
                        if (useSingleRow) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF161616))
                                    .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(14.dp))
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                qualities.forEach { quality ->
                                    BackdropQualitySegment(
                                        quality = quality,
                                        isSelected = quality == currentQuality,
                                        onSelect = {
                                            maybeTriggerFirstTimeTip("visual_environment")
                                            onVisualQualityChange(quality)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0xFF161616))
                                    .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(14.dp))
                                    .padding(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                qualities.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        pair.forEach { quality ->
                                            BackdropQualitySegment(
                                                quality = quality,
                                                isSelected = quality == currentQuality,
                                                onSelect = {
                                                    maybeTriggerFirstTimeTip("visual_environment")
                                                    onVisualQualityChange(quality)
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = currentQuality.description,
                        style = FlinsTheme.typography.metadata,
                        color = FlinsTheme.colors.textMuted
                    )
                }
            }
            Spacer(modifier = Modifier.height(22.dp))
        }

        // 4. Audio & Streaming Engine
        item {
            SettingsSectionHeaderRow(
                title = "AUDIO & STREAMING ENGINE",
                settingKey = "stream_quality",
                onHelpClick = { toggleSectionTip("stream_quality") }
            )
            settingTopicsByKey["stream_quality"]?.let { topic ->
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = topic.key,
                    title = topic.title,
                    explanation = "${topic.summary} ${topic.choicesExplanation}",
                    visible = activeTipKey == topic.key,
                    onDismiss = {
                        activeTipKey = null
                        onDismissSettingTip?.invoke(topic.key)
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            settingTopicsByKey["sponsorblock"]?.let { topic ->
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = topic.key,
                    title = topic.title,
                    explanation = "${topic.summary} ${topic.choicesExplanation}",
                    visible = activeTipKey == topic.key,
                    onDismiss = {
                        activeTipKey = null
                        onDismissSettingTip?.invoke(topic.key)
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Stream Quality Header & Interactive Segmented Tier
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF282828)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = null,
                                    tint = Color(0xFFE0E0E0),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Stream Quality",
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = FlinsTheme.colors.textPrimary
                                )
                                Text(
                                    text = currentStreamQuality.detail,
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF161616))
                                .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(14.dp))
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            StreamQualityPreference.entries.forEach { tier ->
                                val selected = tier == currentStreamQuality
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                        .testTag("stream_quality_${tier.name.lowercase()}")
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) Color(0xFF424242) else Color.Transparent)
                                        .border(
                                            width = if (selected) 1.dp else 0.dp,
                                            color = if (selected) Color(0xFFBDBDBD) else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            maybeTriggerFirstTimeTip("stream_quality")
                                            StreamQualityPrefs.setQuality(context, tier)
                                        }
                                        .padding(horizontal = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = tier.label,
                                        style = FlinsTheme.typography.label,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) Color(0xFFF5F5F5) else FlinsTheme.colors.textSecondary,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    // On-Device Extractor Pipeline Info Card
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF181818))
                            .border(1.dp, Color(0xFF2C2C2C), RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "Extractor Pipeline",
                            style = FlinsTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                            color = FlinsTheme.colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "On-device QuickJS cipher, NewPipe & yt-dlp stream resolution feeding Media3 ExoPlayer directly — zero remote extraction servers.",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textMuted
                        )
                    }

                    // System Equalizer / Equalizer & Effects Entry Card
                    if (onOpenEqualizer != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_equalizer_card")
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF181818))
                                .border(1.dp, Color(0xFF2E2E2E), RoundedCornerShape(14.dp))
                                .clickable { onOpenEqualizer() }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF282828)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = null,
                                    tint = Color(0xFFE0E0E0),
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Equalizer & AudioFX",
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = FlinsTheme.colors.textPrimary
                                )
                                Text(
                                    text = "10-band EQ, AutoEQ, Bass Boost, Loudness & System Equalizer",
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textMuted
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Open Equalizer & Effects",
                                tint = FlinsTheme.colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // SponsorBlock Integration Card & Wrapping Category Chips
                    val sbRepo = remember {
                        com.example.service.sponsorblock.SponsorBlockRepository.getInstance().also { it.bindContext(context) }
                    }
                    val sponsorBlockAvailable = onToggleSponsorBlock != null
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF181818))
                            .border(1.dp, Color(0xFF2C2C2C), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "SponsorBlock Integration",
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = FlinsTheme.colors.textPrimary
                                )
                                Text(
                                    text = if (sponsorBlockAvailable) {
                                        "Auto-skip sponsor, filler, intro & outro segments"
                                    } else {
                                        "SponsorBlock integration unavailable in this playback mode"
                                    },
                                    style = FlinsTheme.typography.metadata,
                                    color = FlinsTheme.colors.textMuted
                                )
                            }
                            if (sponsorBlockAvailable) {
                                androidx.compose.material3.Switch(
                                    checked = isSponsorBlockEnabled,
                                    onCheckedChange = { enabled ->
                                        maybeTriggerFirstTimeTip("sponsorblock")
                                        onToggleSponsorBlock(enabled)
                                    },
                                    modifier = Modifier.testTag("settings_sponsorblock_switch"),
                                    colors = androidx.compose.material3.SwitchDefaults.colors(
                                        checkedThumbColor = FlinsDarkBg,
                                        checkedTrackColor = Color(0xFFF0F0F0),
                                        uncheckedThumbColor = Color(0xFF888888),
                                        uncheckedTrackColor = Color(0xFF282828)
                                    )
                                )
                            }
                        }

                        if (sponsorBlockAvailable && isSponsorBlockEnabled) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                com.example.service.sponsorblock.SponsorBlockRepository.ALL_CATEGORIES.forEach { (catKey, catLabel) ->
                                    var checked by remember(catKey) { mutableStateOf(sbRepo.isCategoryEnabled(catKey)) }
                                    Row(
                                        modifier = Modifier
                                            .height(34.dp)
                                            .testTag("sponsorblock_chip_$catKey")
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (checked) Color(0xFF3A3A3A) else Color(0xFF141414))
                                            .border(
                                                width = 1.dp,
                                                color = if (checked) Color(0xFF8C8C8C) else Color(0xFF2C2C2C),
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .clickable {
                                                val next = !checked
                                                checked = next
                                                sbRepo.setCategoryEnabled(catKey, next)
                                            }
                                            .padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        if (checked) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = Color(0xFFF0F0F0),
                                                modifier = Modifier.size(13.dp)
                                            )
                                        }
                                        Text(
                                            text = catLabel,
                                            style = FlinsTheme.typography.metadata,
                                            color = if (checked) Color(0xFFF5F5F5) else FlinsTheme.colors.textMuted,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(22.dp))
        }


        // 4. Storage & Cache
        item {
            SettingsSectionHeaderRow(
                title = "STORAGE & CACHE",
                settingKey = "storage_cache",
                onHelpClick = { toggleSectionTip("storage_cache") }
            )
            settingTopicsByKey["storage_cache"]?.let { topic ->
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = topic.key,
                    title = topic.title,
                    explanation = "${topic.summary} ${topic.choicesExplanation}",
                    visible = activeTipKey == topic.key,
                    onDismiss = {
                        activeTipKey = null
                        onDismissSettingTip?.invoke(topic.key)
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Stream Cache",
                            style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = FlinsTheme.colors.textPrimary
                        )
                        Text(
                            text = "In-memory resolved stream URLs & artwork cache",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    GlassButton(
                        onClick = {
                            maybeTriggerFirstTimeTip("storage_cache")
                            onClearCacheClick()
                            cacheClearedBanner = true
                        },
                        variant = GlassButtonVariant.SECONDARY,
                        testTag = "clear_cache_button"
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = null,
                            tint = FlinsCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Clear",
                            style = FlinsTheme.typography.button,
                            color = FlinsCyan
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }


        // 4.5. Onboarding & Feature Guide
        if (onOpenFeatureGuide != null || onReplayOnboarding != null) {
            item(key = "settings_onboarding_guide") {
                Text(
                    text = "FEATURE GUIDE & TUTORIAL",
                    style = FlinsTheme.typography.overline,
                    color = FlinsTheme.colors.textMuted,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Explore chapters covering playback, Queue, Library, AudioFX, Together room codes, Analytics, and Settings.",
                            style = FlinsTheme.typography.metadata,
                            color = FlinsTheme.colors.textSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (onOpenFeatureGuide != null) {
                                GlassButton(
                                    onClick = onOpenFeatureGuide,
                                    variant = GlassButtonVariant.SECONDARY,
                                    modifier = Modifier.weight(1f),
                                    testTag = "settings_feature_guide_button"
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.HelpOutline,
                                        contentDescription = null,
                                        tint = Color(0xFFE0E0E0),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Feature Guide",
                                        style = FlinsTheme.typography.button,
                                        color = Color(0xFFF0F0F0)
                                    )
                                }
                            }
                            if (onReplayOnboarding != null) {
                                GlassButton(
                                    onClick = onReplayOnboarding,
                                    variant = GlassButtonVariant.PRIMARY,
                                    modifier = Modifier.weight(1f),
                                    testTag = "settings_replay_onboarding_button"
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = FlinsDarkBg,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Replay Tour",
                                        style = FlinsTheme.typography.button,
                                        color = FlinsDarkBg
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }

        // 5. About FlinsMusic
        item {
            SettingsSectionHeaderRow(
                title = "ABOUT",
                settingKey = "about_updates",
                onHelpClick = { toggleSectionTip("about_updates") }
            )
            settingTopicsByKey["about_updates"]?.let { topic ->
                com.example.ui.components.ContextualSettingTipBanner(
                    settingKey = topic.key,
                    title = topic.title,
                    explanation = "${topic.summary} ${topic.choicesExplanation}",
                    visible = activeTipKey == topic.key,
                    onDismiss = {
                        activeTipKey = null
                        onDismissSettingTip?.invoke(topic.key)
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = FlinsCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Anyfy v${com.example.BuildConfig.VERSION_NAME} (Build ${com.example.BuildConfig.VERSION_CODE})",
                            style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = FlinsTheme.colors.textPrimary
                        )
                    }
                    if (onCheckForUpdates != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onCheckForUpdates() }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = "Check for Updates",
                                tint = FlinsCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Check for Updates",
                                    style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = FlinsTheme.colors.textPrimary
                                )
                                Text(
                                    text = "Verify latest GitHub Releases version",
                                    style = FlinsTheme.typography.metadata,
                                    color = Color(0xFFBDBDBD)
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = Color(0xFFBDBDBD),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "A fluid, living audio environment with real-time listening rooms, reactive liquid glass visuals, and on-device streaming.",
                        style = FlinsTheme.typography.metadata,
                        color = FlinsTheme.colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(Color.White.copy(alpha = 0.08f))
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showLogsDialog = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = "App Logs & Diagnostics",
                            tint = Color(0xFFF0F0F0),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "App Logs & Diagnostics",
                                style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = FlinsTheme.colors.textPrimary
                            )
                            Text(
                                text = "View, copy, or share sanitized playback diagnostics",
                                style = FlinsTheme.typography.metadata,
                                color = Color(0xFFBDBDBD)
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = Color(0xFFBDBDBD),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showWhatsNewDialog = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "What's New",
                            tint = Color(0xFFC0C0C0),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "What's New",
                            style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = FlinsTheme.colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = Color(0xFFBDBDBD), modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showLicensesDialog = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Open Source Licenses",
                            tint = Color(0xFFC0C0C0),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Open Source Licenses & Attributions",
                            style = FlinsTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = FlinsTheme.colors.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = Color(0xFFBDBDBD), modifier = Modifier.size(16.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(120.dp)) // Clearance for bottom navigation/player
        }
    }
}

@Composable
private fun SettingsSectionHeaderRow(
    title: String,
    settingKey: String,
    onHelpClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = FlinsTheme.typography.overline,
            color = FlinsTheme.colors.textMuted
        )
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(onClick = onHelpClick)
                .testTag("setting_help_$settingKey"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.HelpOutline,
                contentDescription = "Explain $title",
                tint = Color(0xFF8C8C8C),
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun BackdropQualitySegment(
    quality: VisualQuality,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(42.dp)
            .testTag("quality_option_${quality.name.lowercase()}")
            .clip(RoundedCornerShape(10.dp))
            .background(if (isSelected) Color(0xFF424242) else Color.Transparent)
            .border(
                width = if (isSelected) 1.dp else 0.dp,
                color = if (isSelected) Color(0xFFBDBDBD) else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = quality.label,
            style = FlinsTheme.typography.label,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) Color(0xFFF5F5F5) else FlinsTheme.colors.textSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}
