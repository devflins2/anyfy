package com.example.service.onboarding

import android.content.Context
import android.content.SharedPreferences
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OnboardingPersistenceState(
    val welcomeSeen: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val completedChapters: Set<String> = emptySet(),
    val seenSettingTips: Set<String> = emptySet(),
    val lastAppVersion: Int = 0
)

/**
 * Lightweight SharedPreferences persistence for first-time onboarding, chapter completion,
 * contextual Settings explanations, and app-upgrade safety.
 *
 * Upgrading versions never resets completed onboarding or any user preferences/playback data.
 */
class OnboardingPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(readStateFromPrefs())
    val state: StateFlow<OnboardingPersistenceState> = _state.asStateFlow()

    companion object {
        const val PREFS_NAME = "anyfy_onboarding_prefs"
        private const val KEY_WELCOME_SEEN = "welcome_seen"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_COMPLETED_CHAPTERS = "completed_chapters"
        private const val KEY_SEEN_SETTING_TIPS = "seen_setting_tips"
        private const val KEY_LAST_APP_VERSION = "last_app_version"

        @Volatile
        private var instance: OnboardingPreferences? = null

        fun getInstance(context: Context): OnboardingPreferences {
            return instance ?: synchronized(this) {
                instance ?: OnboardingPreferences(context).also { instance = it }
            }
        }
    }

    private fun readStateFromPrefs(): OnboardingPersistenceState {
        return OnboardingPersistenceState(
            welcomeSeen = prefs.getBoolean(KEY_WELCOME_SEEN, false),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
            completedChapters = prefs.getStringSet(KEY_COMPLETED_CHAPTERS, emptySet()).orEmpty().toSet(),
            seenSettingTips = prefs.getStringSet(KEY_SEEN_SETTING_TIPS, emptySet()).orEmpty().toSet(),
            lastAppVersion = prefs.getInt(KEY_LAST_APP_VERSION, 0)
        )
    }

    /**
     * Records app version updates without ever resetting completed tutorials, seen welcome state,
     * contextual setting tips, or any unrelated user/playback preferences.
     *
     * Returns true ONLY if first-launch welcome animation should auto-present.
     */
    fun resolveFirstLaunchAndUpgrade(currentVersionCode: Int = BuildConfig.VERSION_CODE): Boolean {
        val current = readStateFromPrefs()
        if (currentVersionCode > current.lastAppVersion) {
            prefs.edit().putInt(KEY_LAST_APP_VERSION, currentVersionCode).apply()
            _state.value = readStateFromPrefs()
        }
        return !current.welcomeSeen && !current.onboardingCompleted
    }

    fun markWelcomeSeen(currentVersionCode: Int = BuildConfig.VERSION_CODE) {
        val prev = _state.value
        val nextLastVersion = maxOf(prev.lastAppVersion, currentVersionCode)
        prefs.edit()
            .putBoolean(KEY_WELCOME_SEEN, true)
            .putInt(KEY_LAST_APP_VERSION, nextLastVersion)
            .apply()
        _state.value = prev.copy(welcomeSeen = true, lastAppVersion = nextLastVersion)
    }

    fun markChapterCompleted(chapterId: String) {
        if (chapterId.isBlank()) return
        val prev = _state.value
        val updated = prev.completedChapters + chapterId
        prefs.edit()
            .putStringSet(KEY_COMPLETED_CHAPTERS, updated.toSet())
            .apply()
        _state.value = prev.copy(completedChapters = updated)
    }

    fun markOnboardingCompleted(markAllChapters: Boolean = false, allChapterIds: Collection<String> = emptyList()) {
        val prev = _state.value
        val updatedChapters = if (markAllChapters) {
            prev.completedChapters + allChapterIds
        } else {
            prev.completedChapters
        }
        val nextVersion = maxOf(prev.lastAppVersion, BuildConfig.VERSION_CODE)
        prefs.edit()
            .putBoolean(KEY_WELCOME_SEEN, true)
            .putBoolean(KEY_ONBOARDING_COMPLETED, true)
            .putStringSet(KEY_COMPLETED_CHAPTERS, updatedChapters.toSet())
            .putInt(KEY_LAST_APP_VERSION, nextVersion)
            .apply()
        _state.value = prev.copy(
            welcomeSeen = true,
            onboardingCompleted = true,
            completedChapters = updatedChapters,
            lastAppVersion = nextVersion
        )
    }

    fun isSettingTipSeen(settingKey: String): Boolean {
        return _state.value.seenSettingTips.contains(settingKey)
    }

    fun markSettingTipSeen(settingKey: String) {
        if (settingKey.isBlank()) return
        val prev = _state.value
        if (prev.seenSettingTips.contains(settingKey)) return
        val updated = prev.seenSettingTips + settingKey
        prefs.edit()
            .putStringSet(KEY_SEEN_SETTING_TIPS, updated.toSet())
            .apply()
        _state.value = prev.copy(seenSettingTips = updated)
    }

    /**
     * Explicit user replay action from Settings: allows re-watching onboarding without clearing
     * any app settings, accounts, playback state, or user data.
     */
    fun getStateSnapshot(): OnboardingPersistenceState = _state.value
}
