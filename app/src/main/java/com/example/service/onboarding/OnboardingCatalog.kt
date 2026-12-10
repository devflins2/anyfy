package com.example.service.onboarding

import com.example.viewmodel.MainTab

enum class OnboardingChapterId(val id: String) {
    WELCOME("welcome"),
    HOME_DISCOVERY("home_discovery"),
    PLAYER_QUEUE("player_queue"),
    LIBRARY_PLAYLISTS("library_playlists"),
    AUDIO_EQUALIZER("audio_equalizer"),
    TOGETHER("together"),
    ANALYTICS_WRAPPED("analytics_wrapped"),
    SETTINGS_ADVANCED("settings_advanced")
}

data class OnboardingFeatureBullet(
    val name: String,
    val description: String
)

data class OnboardingChapter(
    val id: String,
    val number: Int,
    val title: String,
    val subtitle: String,
    val summary: String,
    val targetTab: MainTab? = null,
    val opensSettingsPreview: Boolean = false,
    val features: List<OnboardingFeatureBullet>
)

data class SettingGuideTopic(
    val key: String,
    val title: String,
    val sectionName: String,
    val summary: String,
    val choicesExplanation: String,
    val adminOnly: Boolean = false
)

/**
 * Authoritative catalog of real implemented Anyfy features and Settings explanations.
 * Only verified existing features are listed; restricted admin entries are filtered unless isAdmin = true.
 */
object OnboardingCatalog {

    const val WELCOME_TAGLINE = "Your Music. Your World."

    fun buildChapters(isAdmin: Boolean): List<OnboardingChapter> {
        val settingsBullets = mutableListOf(
            OnboardingFeatureBullet(
                "Account",
                "View your signed-in account, customize your display name or custom Home greeting, and sign out."
            ),
            OnboardingFeatureBullet(
                "YouTube Music Integration",
                "Sync your YouTube Music library, sign in via Web session, switch between multiple accounts, or disconnect."
            )
        )
        if (isAdmin) {
            settingsBullets += OnboardingFeatureBullet(
                "Administration (Admin Only)",
                "Open Together Servers Console to test, add, activate, or manage Socket.IO cluster endpoints."
            )
        }
        settingsBullets += listOf(
            OnboardingFeatureBullet(
                "Dynamic Backdrop Quality",
                "Select Auto, High, Balanced, or Battery Saver to tune GPU blur and reactive fluid canvas load."
            ),
            OnboardingFeatureBullet(
                "Stream Quality & Extractor Pipeline",
                "Choose High, Balanced, or Data Saver bandwidth tiers powered on-device by QuickJS, NewPipe, and yt-dlp."
            ),
            OnboardingFeatureBullet(
                "Equalizer & AudioFX",
                "Jump directly into 10-band EQ, AutoEQ headphone calibration, Bass Boost, Virtualizer, Loudness, Reverb, and Crossfade."
            ),
            OnboardingFeatureBullet(
                "SponsorBlock Integration",
                "Auto-skip Sponsor, Self-Promo, Interaction, Intro, Outro, Non-Music, Preview, or Filler segments."
            ),
            OnboardingFeatureBullet(
                "Storage & Cache",
                "Clear resolved stream URLs, lyrics cache, shares, audio cache, and artwork cache without touching playlists."
            ),
            OnboardingFeatureBullet(
                "About, Updates & Diagnostics",
                "Inspect build version, Check for Updates, view/share sanitized App Logs, read What's New, and replay this Feature Guide."
            )
        )

        return listOf(
            OnboardingChapter(
                id = OnboardingChapterId.WELCOME.id,
                number = 1,
                title = "Welcome",
                subtitle = WELCOME_TAGLINE,
                summary = "Anyfy brings your YouTube Music catalog together with on-device Media3 playback, tuned audio DSP, personal analytics, and synchronized listening rooms.",
                targetTab = MainTab.HOME,
                features = listOf(
                    OnboardingFeatureBullet(
                        "On-Device Streaming Engine",
                        "QuickJS cipher, NewPipe, and yt-dlp resolve audio directly on your phone into Media3 ExoPlayer."
                    ),
                    OnboardingFeatureBullet(
                        "Non-Destructive Controls",
                        "Replay any chapter or open contextual Feature Guides anytime from Settings without interrupting music."
                    )
                )
            ),
            OnboardingChapter(
                id = OnboardingChapterId.HOME_DISCOVERY.id,
                number = 2,
                title = "Home & Discovery",
                subtitle = "BROWSE, SEARCH & CATALOGS",
                summary = "Explore personalized recommendations, real YouTube Music charts, and deep artist/album pages.",
                targetTab = MainTab.HOME,
                features = listOf(
                    OnboardingFeatureBullet(
                        "Home",
                        "Quick Access cards, Vibes & Quick Mixes filters, Recommended Music, Recently Played, Popular Artists, Albums & EPs, plus header backdrop quality control."
                    ),
                    OnboardingFeatureBullet(
                        "Search & Explore",
                        "Search All, Songs, Videos, Artists, Albums, and Playlists with sorting (Relevance, A-Z, Recently Released), history, and direct YouTube link lookup."
                    ),
                    OnboardingFeatureBullet(
                        "Songs, Artists & Albums",
                        "Open artist pages for top tracks, full discography, and similar artists, or open album tracklists directly."
                    ),
                    OnboardingFeatureBullet(
                        "Charts & Moods",
                        "Tap Explore Charts, Moods & Genres from Home or Search to browse global Charts and curated Mood & Genre hubs."
                    )
                )
            ),
            OnboardingChapter(
                id = OnboardingChapterId.PLAYER_QUEUE.id,
                number = 3,
                title = "Player & Queue",
                subtitle = "PLAYBACK, LYRICS & CONTROLS",
                summary = "Full control from the floating MiniPlayer or Full Player without ever creating duplicate audio sessions.",
                targetTab = MainTab.HOME,
                features = listOf(
                    OnboardingFeatureBullet(
                        "Music Player",
                        "Expand MiniPlayer for reactive backdrop artwork, Fluid Audio Visualizer (tap to switch styles), Playback Speed (0.25x-3.0x), Sleep Timer, and Song Details."
                    ),
                    OnboardingFeatureBullet(
                        "Queue Management",
                        "Open the Queue sheet to drag-reorder or move tracks up/down, remove tracks, save the queue as a playlist, or clear it."
                    ),
                    OnboardingFeatureBullet(
                        "Play Next & Add to Queue",
                        "Use the track menu (⋮) on any song to queue it right after the current track or append to the end."
                    ),
                    OnboardingFeatureBullet(
                        "Shuffle & Repeat",
                        "Toggle Shuffle and cycle Repeat modes (Off, Repeat All, Repeat One) directly in the Full Player."
                    ),
                    OnboardingFeatureBullet(
                        "Lyrics & Like / Unlike",
                        "Switch to word-synced/line-synced Lyrics with +/-0.5s timing offsets, custom LRC editor, offline lyrics pin, and Lyric Card PNG export; tap Like to sync favorites."
                    )
                )
            ),
            OnboardingChapter(
                id = OnboardingChapterId.LIBRARY_PLAYLISTS.id,
                number = 4,
                title = "Library & Playlists",
                subtitle = "YOUR COLLECTION & SYNC",
                summary = "Organize playlists, import external links cleanly, and keep your YouTube Music library in sync.",
                targetTab = MainTab.LIBRARY,
                features = listOf(
                    OnboardingFeatureBullet(
                        "Library",
                        "Browse Liked Songs, Playlists, Albums, Artists, and Recently Played with sorting (Default, A-Z, By Artist / Most Tracks)."
                    ),
                    OnboardingFeatureBullet(
                        "Playlist Creation & Management",
                        "Create playlists, rename titles/descriptions, add songs, reorder tracks, and select multiple tracks for removal."
                    ),
                    OnboardingFeatureBullet(
                        "Playlist Import",
                        "Paste public Spotify or YouTube Music playlist links in the Importer, verify/swap matched candidates, and import using the top-right action button."
                    ),
                    OnboardingFeatureBullet(
                        "YouTube Music Synchronization",
                        "Two-way sync refreshes your remote playlists, liked songs, albums, and artists and pushes supported playlist edits back to YouTube Music."
                    )
                )
            ),
            OnboardingChapter(
                id = OnboardingChapterId.AUDIO_EQUALIZER.id,
                number = 5,
                title = "Audio & Equalizer",
                subtitle = "DSP, AUTOEQ & OUTPUT DEVICES",
                summary = "Shape your sound stage, calibrate headphones with AutoEQ, pick audio outputs, and manage stream quality.",
                targetTab = MainTab.LIBRARY,
                features = listOf(
                    OnboardingFeatureBullet(
                        "Equalizer & DSP",
                        "10-band parametric curve (31 Hz-16 kHz, +/-12 dB), Preamp gain (-30..0 dB), Bass Boost, Soundstage Virtualizer, Loudness Enhancer, Acoustic Reverb, and Track Crossfade."
                    ),
                    OnboardingFeatureBullet(
                        "AutoEQ & Audio Presets",
                        "Choose from 22 built-in equalizer presets or apply AutoEQ headphone calibration curves from built-in targets and live index lookup."
                    ),
                    OnboardingFeatureBullet(
                        "Audio Devices & Volume",
                        "Open Audio Devices in the player to adjust media volume and switch between deduplicated Bluetooth, Wired, USB, or Phone Speaker outputs."
                    ),
                    OnboardingFeatureBullet(
                        "Stream Quality",
                        "Pick High, Balanced, or Data Saver in Settings to control audio bitrate resolution."
                    )
                )
            ),
            OnboardingChapter(
                id = OnboardingChapterId.TOGETHER.id,
                number = 6,
                title = "Together Listening",
                subtitle = "ROOM-CODE REAL-TIME PARTIES",
                summary = "Listen together in real time using simple backend-validated Room Codes (such as FM-2269)—no invitation links needed.",
                targetTab = MainTab.TOGETHER,
                features = listOf(
                    OnboardingFeatureBullet(
                        "Create Room & Room Codes",
                        "Start a Public or Private room and get an active backend room code (e.g. FM-2269) with one-tap Copy Code."
                    ),
                    OnboardingFeatureBullet(
                        "Join by Room Code",
                        "Enter or paste a host's room code to validate availability, preview room info, and join live over Socket.IO without restarting the host's song."
                    ),
                    OnboardingFeatureBullet(
                        "Live Sync, Chat & Moderation",
                        "Share queue items, react with live emoji bubbles, submit song requests, and use host moderation tools (Lock Room, Mute Chat, Kick, Transfer Host) with automatic reconnect recovery."
                    )
                )
            ),
            OnboardingChapter(
                id = OnboardingChapterId.ANALYTICS_WRAPPED.id,
                number = 7,
                title = "Analytics & Wrapped",
                subtitle = "LISTENING INSIGHTS & MIXES",
                summary = "Review your real listening history inside Library -> Insights without fabricated metrics.",
                targetTab = MainTab.LIBRARY,
                features = listOf(
                    OnboardingFeatureBullet(
                        "Analytics",
                        "Inspect date-filtered listening totals, 5-axis Audio Fingerprint Radar, 24-hour Listening Clock, Decade Breakdown, PNG Receipt export, and History Cleanup."
                    ),
                    OnboardingFeatureBullet(
                        "Monthly Recap",
                        "Step across months to view daily rhythm bars, top songs/artists/albums, YouTube Music history blend, and save/share monthly mixes."
                    ),
                    OnboardingFeatureBullet(
                        "Yearly Wrapped & Mixes",
                        "Swipe through your interactive Yearly Wrapped story cards with shareable summaries, plus build custom mixes in Replay Mix."
                    )
                )
            ),
            OnboardingChapter(
                id = OnboardingChapterId.SETTINGS_ADVANCED.id,
                number = 8,
                title = "Settings & Controls",
                subtitle = "PREFERENCES, CACHE & GUIDE",
                summary = "Understand every preference panel and open contextual tips whenever you explore Settings for the first time.",
                targetTab = MainTab.HOME,
                opensSettingsPreview = true,
                features = settingsBullets
            )
        )
    }

    fun buildSettingsTopics(isAdmin: Boolean): List<SettingGuideTopic> {
        val topics = mutableListOf(
            SettingGuideTopic(
                key = "account",
                title = "Account & Greeting",
                sectionName = "ACCOUNT",
                summary = "Manage your Anyfy profile identity, Home greeting text, and sign-out session.",
                choicesExplanation = "Edit Name opens Display Name or Custom Greeting customization; Sign Out clears active session credentials safely."
            ),
            SettingGuideTopic(
                key = "youtube_music",
                title = "YouTube Music Integration",
                sectionName = "YOUTUBE MUSIC INTEGRATION",
                summary = "Connect your Google/YouTube Music session so libraries, likes, and personalized shelves stay synced.",
                choicesExplanation = "Sync Library pulls fresh playlists and likes; Switch lets you move between multiple connected accounts; Disconnect signs out only the active YT Music cookie."
            ),
            SettingGuideTopic(
                key = "administration",
                title = "Together Servers Console",
                sectionName = "ADMINISTRATION",
                summary = "Admin-only cluster management for Together Socket.IO backend servers.",
                choicesExplanation = "Inspect health latency, test connections, switch active relay endpoints, or edit HTTPS/WSS routes with SSRF protection.",
                adminOnly = true
            ),
            SettingGuideTopic(
                key = "visual_environment",
                title = "Dynamic Backdrop Quality",
                sectionName = "VISUAL ENVIRONMENT",
                summary = "Balances atmospheric blur and fluid visual canvas smoothness against GPU & battery usage.",
                choicesExplanation = "Auto adapts to device capability; High renders full fidelity; Balanced smooths everyday performance; Battery Saver reduces render load."
            ),
            SettingGuideTopic(
                key = "stream_quality",
                title = "Stream Quality & Extractor Pipeline",
                sectionName = "AUDIO & STREAMING ENGINE",
                summary = "Chooses audio stream bandwidth selected by Anyfy's on-device QuickJS, NewPipe & yt-dlp pipeline.",
                choicesExplanation = "High prioritizes peak Opus/AAC bitrate; Balanced pairs crisp quality with moderate data; Data Saver keeps bandwidth light on mobile networks."
            ),
            SettingGuideTopic(
                key = "equalizer_fx",
                title = "Equalizer & AudioFX",
                sectionName = "AUDIO & STREAMING ENGINE",
                summary = "Opens full DSP studio with 10-band EQ curves, AutoEQ headphone profiles, Bass Boost, Virtualizer, Loudness, Reverb, and Crossfade.",
                choicesExplanation = "Uses Android DynamicsProcessing on Android 9+ or hardware Equalizer + DSP effects on older Android versions, plus optional System Equalizer."
            ),
            SettingGuideTopic(
                key = "sponsorblock",
                title = "SponsorBlock Integration",
                sectionName = "AUDIO & STREAMING ENGINE",
                summary = "Automatically skips non-musical segments inside supported YouTube music/video tracks.",
                choicesExplanation = "Master switch turns auto-skip on or off; individual category chips (Sponsor, Self-Promo, Interaction, Intro, Outro, Non-Music, Preview, Filler) customize what gets skipped."
            ),
            SettingGuideTopic(
                key = "storage_cache",
                title = "Storage & Cache",
                sectionName = "STORAGE & CACHE",
                summary = "Removes temporary cached stream URLs, lyrics cache, share exports, 40 MB transient audio chunks, and artwork cache.",
                choicesExplanation = "Clearing cache frees space and resolves stale stream URLs without deleting your liked songs, playlists, accounts, or EQ presets."
            ),
            SettingGuideTopic(
                key = "about_updates",
                title = "Updates, Diagnostics & Feature Guide",
                sectionName = "ABOUT",
                summary = "Verify GitHub Releases updates, inspect/share sanitized playback logs, read What's New, and reopen the onboarding tour anytime.",
                choicesExplanation = "Updates are downloaded and verified against release checksums locally; Diagnostics strips sensitive tokens before sharing."
            )
        )
        return topics.filter { !it.adminOnly || isAdmin }
    }
}
