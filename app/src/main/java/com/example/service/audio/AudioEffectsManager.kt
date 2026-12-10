package com.example.service.audio

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import kotlin.math.abs

/**
 * Single on-device DSP controller bound strictly to Anyfy's single ExoPlayer audioSessionId.
 * Supports true 10-band parametric/graphic equalization via DynamicsProcessing (API 28+)
 * with automatic fallback to standard Android Equalizer (API 26+), plus BassBoost,
 * Virtualizer, PresetReverb, and Crossfade preferences.
 */
class AudioEffectsManager private constructor(initialContext: Context?) {

    @Volatile
    private var context: Context? = initialContext?.applicationContext

    companion object {
        private const val TAG = "AudioEffectsManager"
        private const val PREFS_NAME = "anyfy_audio_effects"
        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_BANDS_DB = "eq_bands_db"
        private const val KEY_PREAMP_DB = "eq_preamp_db"
        private const val KEY_AUTOEQ_LABEL = "autoeq_label"
        private const val KEY_AUTOEQ_BANDS = "autoeq_bands"
        private const val KEY_BASS_ENABLED = "bass_enabled"
        private const val KEY_BASS_STRENGTH = "bass_strength"
        private const val KEY_VIRT_ENABLED = "virt_enabled"
        private const val KEY_VIRT_STRENGTH = "virt_strength"
        private const val KEY_REVERB_PRESET = "reverb_preset"
        private const val KEY_LOUDNESS_ENABLED = "loudness_enabled"
        private const val KEY_LOUDNESS_GAIN = "loudness_gain_mb"
        private const val KEY_CROSSFADE_ENABLED = "crossfade_enabled"
        private const val KEY_CROSSFADE_SEC = "crossfade_sec"
        private const val KEY_PREFERRED_ROUTE_KEY = "preferred_audio_route_key"
        private const val KEY_PREFERRED_ROUTE_ID = "preferred_audio_route_id"

        data class RawAudioOutputDescriptor(
            val id: Int,
            val deviceType: Int,
            val productName: String,
            val address: String = "",
            val routeId: String = "",
            val isMediaRouterRoute: Boolean = false,
            val isActiveFromSystem: Boolean = false
        )

        internal fun mediaProfilePriority(deviceType: Int): Int = when (deviceType) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> 5
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> 4
            AudioDeviceInfo.TYPE_HEARING_AID -> 3
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> 4
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> 4
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> 2
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> 1
            else -> 2
        }

        private fun normalizeHardwareAddress(address: String): String {
            val clean = address.trim().uppercase()
            return if (clean == "00:00:00:00:00:00" || clean == "02:00:00:00:00:00") "" else clean
        }

        /**
         * Pure physical-route deduplication engine combining AudioManager AudioDeviceInfo and MediaRouter2 routes.
         * Merges SCO + A2DP + BLE profiles of the same physical headset into one selectable entry (preferring A2DP/BLE
         * for media playback) while keeping genuinely different physical devices with identical display names distinct.
         */
        fun deduplicateAndBuildOutputDevices(
            rawDescriptors: List<RawAudioOutputDescriptor>,
            preferredRouteKey: String? = null,
            preferredDeviceId: Int? = null,
            deviceModelName: String = Build.MODEL.orEmpty(),
            activeMediaRouterRouteId: String? = null
        ): List<AudioOutputDevice> {
            data class MutableBucket(
                var primary: RawAudioOutputDescriptor,
                val alternateIds: MutableList<Int> = mutableListOf(),
                val seenTypes: MutableSet<Int> = mutableSetOf(),
                var bestRouteId: String = "",
                var systemActive: Boolean = false,
                var bestAddress: String = ""
            )

            val buckets = linkedMapOf<String, MutableBucket>()

            fun classifyDescriptor(raw: RawAudioOutputDescriptor): Triple<AudioOutputRouteCategory, String, Boolean>? {
                return when (raw.deviceType) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ->
                        Triple(AudioOutputRouteCategory.PHONE_SPEAKER, deviceModelName.ifBlank { "Built-in Speaker" }, false)
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES ->
                        Triple(AudioOutputRouteCategory.WIRED_HEADSET, "Wired Headphones", false)
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_HEARING_AID ->
                        Triple(AudioOutputRouteCategory.BLUETOOTH, "Bluetooth Headset", true)
                    AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                        Triple(AudioOutputRouteCategory.BLUETOOTH, "Bluetooth Speaker", true)
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY ->
                        Triple(AudioOutputRouteCategory.USB_AUDIO, "USB Audio DAC", false)
                    AudioDeviceInfo.TYPE_HDMI,
                    AudioDeviceInfo.TYPE_HDMI_ARC ->
                        Triple(AudioOutputRouteCategory.HDMI_OR_EXTERNAL, "HDMI Output", false)
                    else -> null
                }
            }

            // Sort AudioManager descriptors before pure MediaRouter2 descriptors so AudioDeviceInfo IDs always win primary ID
            val ordered = rawDescriptors.sortedWith(
                compareBy<RawAudioOutputDescriptor> { it.isMediaRouterRoute }
                    .thenByDescending { mediaProfilePriority(it.deviceType) }
            )

            for (raw in ordered) {
                val (category, label, _) = classifyDescriptor(raw) ?: continue
                val cleanAddr = normalizeHardwareAddress(raw.address)
                val cleanProduct = raw.productName.trim()
                val normalizedName = cleanProduct.lowercase()

                val targetBucketKey: String = when (category) {
                    AudioOutputRouteCategory.PHONE_SPEAKER -> "speaker:builtin"
                    AudioOutputRouteCategory.BLUETOOTH -> {
                        if (cleanAddr.isNotEmpty()) {
                            "bt_addr:$cleanAddr"
                        } else {
                            // Merge multi-profile (A2DP + SCO) or multi-API (AudioManager + MediaRouter2) for the same
                            // physical device when addresses are hidden, WITHOUT merging two different headsets that
                            // have the same name and the exact same AudioDeviceInfo profile type from AudioManager.
                            val existingMatch = buckets.entries.firstOrNull { (_, bucket) ->
                                val bucketCategory = classifyDescriptor(bucket.primary)?.first
                                val bucketName = bucket.primary.productName.trim().lowercase()
                                val sameAddressCompatible = bucket.bestAddress.isEmpty() || cleanAddr.isEmpty()
                                val canMergeProfile = raw.isMediaRouterRoute || !bucket.seenTypes.contains(raw.deviceType)
                                bucketCategory == AudioOutputRouteCategory.BLUETOOTH &&
                                    normalizedName.isNotBlank() &&
                                    bucketName == normalizedName &&
                                    sameAddressCompatible &&
                                    canMergeProfile
                            }?.key
                            existingMatch ?: "bt_dev:${normalizedName.ifBlank { "bluetooth" }}_${raw.deviceType}_${raw.id}_${raw.routeId}"
                        }
                    }
                    AudioOutputRouteCategory.WIRED_HEADSET -> {
                        if (cleanAddr.isNotEmpty()) "wired_addr:$cleanAddr"
                        else {
                            val existingWired = buckets.entries.firstOrNull { (_, bucket) ->
                                classifyDescriptor(bucket.primary)?.first == AudioOutputRouteCategory.WIRED_HEADSET &&
                                    !bucket.seenTypes.contains(raw.deviceType) &&
                                    bucket.primary.productName.trim().equals(cleanProduct, ignoreCase = true)
                            }?.key
                            existingWired ?: "wired:${normalizedName.ifBlank { "wired" }}_${raw.id}"
                        }
                    }
                    AudioOutputRouteCategory.USB_AUDIO -> {
                        if (cleanAddr.isNotEmpty()) "usb_addr:$cleanAddr"
                        else "usb:${normalizedName.ifBlank { "usb" }}_${raw.id}"
                    }
                    AudioOutputRouteCategory.HDMI_OR_EXTERNAL -> "ext:${normalizedName.ifBlank { "ext" }}_${raw.deviceType}_${raw.id}"
                }

                val existing = buckets[targetBucketKey]
                if (existing == null) {
                    buckets[targetBucketKey] = MutableBucket(
                        primary = raw,
                        alternateIds = mutableListOf<Int>().apply { if (raw.id > 0) add(raw.id) },
                        seenTypes = mutableSetOf<Int>().apply { add(raw.deviceType) },
                        bestRouteId = raw.routeId,
                        systemActive = raw.isActiveFromSystem || (!activeMediaRouterRouteId.isNullOrBlank() && activeMediaRouterRouteId == raw.routeId),
                        bestAddress = cleanAddr
                    )
                } else {
                    if (raw.id > 0 && !existing.alternateIds.contains(raw.id)) {
                        existing.alternateIds.add(raw.id)
                    }
                    existing.seenTypes.add(raw.deviceType)
                    if (existing.bestAddress.isEmpty() && cleanAddr.isNotEmpty()) {
                        existing.bestAddress = cleanAddr
                    }
                    if (existing.bestRouteId.isBlank() && raw.routeId.isNotBlank()) {
                        existing.bestRouteId = raw.routeId
                    }
                    if (raw.isActiveFromSystem || (!activeMediaRouterRouteId.isNullOrBlank() && activeMediaRouterRouteId == raw.routeId)) {
                        existing.systemActive = true
                    }
                    // Prefer real AudioDeviceInfo ID over MediaRouter2 synthetic ID, and A2DP/BLE over SCO for media routing
                    val shouldReplacePrimary = when {
                        existing.primary.isMediaRouterRoute && !raw.isMediaRouterRoute -> true
                        !existing.primary.isMediaRouterRoute && raw.isMediaRouterRoute -> false
                        else -> mediaProfilePriority(raw.deviceType) > mediaProfilePriority(existing.primary.deviceType)
                    }
                    if (shouldReplacePrimary) {
                        existing.primary = raw
                    }
                }
            }

            val preliminary = buckets.values.map { bucket ->
                val raw = bucket.primary
                val (category, defaultLabel, isWireless) = classifyDescriptor(raw)!!
                val cleanName = when (category) {
                    AudioOutputRouteCategory.PHONE_SPEAKER -> "Phone Speaker"
                    else -> raw.productName.trim().takeIf {
                        it.isNotBlank() &&
                            !it.equals(defaultLabel, ignoreCase = true) &&
                            !it.equals("Bluetooth Audio", ignoreCase = true) &&
                            !it.equals("Bluetooth Headset", ignoreCase = true)
                    } ?: defaultLabel
                }
                AudioOutputDevice(
                    id = raw.id,
                    name = cleanName,
                    typeLabel = defaultLabel,
                    isWireless = isWireless,
                    isActive = false,
                    routeCategory = category,
                    hardwareAddress = bucket.bestAddress,
                    routeId = bucket.bestRouteId,
                    alternateDeviceIds = bucket.alternateIds.distinct(),
                    deviceType = raw.deviceType,
                    supportsMediaRouting = !raw.isMediaRouterRoute || raw.id > 0
                )
            }

            if (preliminary.isEmpty()) return emptyList()

            // Determine active route priority:
            // 1. Explicit persisted/user-selected preference (if that physical device is still connected)
            // 2. System active route (MediaRouter2 selectedRoute / AudioManager state)
            // 3. Automatic Android media routing default: Bluetooth / USB / Wired > Phone Speaker
            val sorted = preliminary.sortedWith(
                compareBy<AudioOutputDevice> {
                    when (it.routeCategory) {
                        AudioOutputRouteCategory.PHONE_SPEAKER -> 0
                        AudioOutputRouteCategory.WIRED_HEADSET -> 1
                        AudioOutputRouteCategory.USB_AUDIO -> 2
                        AudioOutputRouteCategory.BLUETOOTH -> 3
                        AudioOutputRouteCategory.HDMI_OR_EXTERNAL -> 4
                    }
                }.thenBy { it.name.lowercase() }
            ).toMutableList()

            var activeIdx = if (!preferredRouteKey.isNullOrBlank()) {
                sorted.indexOfFirst { it.stableRouteKey == preferredRouteKey || (preferredDeviceId != null && (it.id == preferredDeviceId || preferredDeviceId in it.alternateDeviceIds)) }
            } else -1

            if (activeIdx < 0 && preferredDeviceId != null) {
                activeIdx = sorted.indexOfFirst { it.id == preferredDeviceId || preferredDeviceId in it.alternateDeviceIds }
            }
            if (activeIdx < 0) {
                activeIdx = sorted.indexOfFirst { dev ->
                    val b = buckets.values.firstOrNull { it.primary.id == dev.id && it.primary.deviceType == dev.deviceType }
                    b?.systemActive == true
                }
            }
            if (activeIdx < 0) {
                activeIdx = sorted.indexOfFirst { it.isWireless || it.routeCategory == AudioOutputRouteCategory.WIRED_HEADSET || it.routeCategory == AudioOutputRouteCategory.USB_AUDIO }
                    .takeIf { it >= 0 } ?: 0
            }

            return sorted.mapIndexed { idx, dev -> dev.copy(isActive = idx == activeIdx) }
        }

        @Volatile
        private var instance: AudioEffectsManager? = null

        fun getInstance(context: Context? = null): AudioEffectsManager {
            val existing = instance
            if (existing != null) {
                val appCtx = context?.applicationContext
                if (appCtx != null && existing.context !== appCtx) {
                    existing.context = appCtx
                }
                return existing
            }
            return synchronized(this) {
                val cur = instance
                if (cur != null) {
                    val appCtx = context?.applicationContext
                    if (appCtx != null && cur.context !== appCtx) {
                        cur.context = appCtx
                    }
                    cur
                } else {
                    AudioEffectsManager(context?.applicationContext).also { instance = it }
                }
            }
        }
    }

    private val _state = MutableStateFlow(AudioEffectsState())
    val state: StateFlow<AudioEffectsState> = _state.asStateFlow()

    private val _outputDevices = MutableStateFlow<List<AudioOutputDevice>>(emptyList())
    val outputDevices: StateFlow<List<AudioOutputDevice>> = _outputDevices.asStateFlow()

    private val _routeStatusMessage = MutableStateFlow<String?>(null)
    val routeStatusMessage: StateFlow<String?> = _routeStatusMessage.asStateFlow()

    private val _musicVolumeFraction = MutableStateFlow(0.7f)
    val musicVolumeFraction: StateFlow<Float> = _musicVolumeFraction.asStateFlow()

    @Volatile
    private var preferredRouteKey: String? = null

    @Volatile
    private var preferredDeviceId: Int? = null

    @Volatile
    var onPreferredDeviceFallbackListener: (() -> Unit)? = null

    private var audioDeviceCallbackRegistered = false

    private var savedAutoEqBands: List<Float>? = null
    private var savedAutoEqLabel: String? = null

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var legacyEqualizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var presetReverb: PresetReverb? = null

    init {
        loadPreferences()
        registerAudioDeviceCallbackIfNeeded()
        refreshOutputDevices()
    }

    private fun registerAudioDeviceCallbackIfNeeded() {
        if (audioDeviceCallbackRegistered) return
        val ctx = context ?: return
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    refreshOutputDevices()
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    val activePreferred = preferredRouteKey
                    val removedIds = removedDevices?.map { it.id }?.toSet().orEmpty()
                    val list = getAvailableOutputDevices()
                    val preferredStillPresent = activePreferred == null || list.any { it.stableRouteKey == activePreferred }
                    val removedPreferredById = preferredDeviceId != null && preferredDeviceId in removedIds
                    if (!preferredStillPresent || removedPreferredById) {
                        clearPreferredOutputRoute(reason = "Output device disconnected; switched to available route")
                        onPreferredDeviceFallbackListener?.invoke()
                    } else {
                        _outputDevices.value = list
                    }
                    _musicVolumeFraction.value = getMusicStreamVolumeFraction()
                }
            }, Handler(Looper.getMainLooper()))
            audioDeviceCallbackRegistered = true
        } catch (_: Throwable) {}
    }

    private fun loadPreferences() {
        val ctx = context ?: return
        try {
            val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val bands = parseFloatList(prefs.getString(KEY_BANDS_DB, null)) ?: List(10) { 0f }
            val preamp = prefs.getFloat(KEY_PREAMP_DB, 0f).coerceIn(-30f, 0f)
            savedAutoEqLabel = prefs.getString(KEY_AUTOEQ_LABEL, null)
            savedAutoEqBands = parseFloatList(prefs.getString(KEY_AUTOEQ_BANDS, null))
            val reverbName = prefs.getString(KEY_REVERB_PRESET, ReverbEffectPreset.NONE.name) ?: ReverbEffectPreset.NONE.name
            val reverb = runCatching { ReverbEffectPreset.valueOf(reverbName) }.getOrDefault(ReverbEffectPreset.NONE)
            preferredRouteKey = prefs.getString(KEY_PREFERRED_ROUTE_KEY, null)?.takeIf { it.isNotBlank() }
            preferredDeviceId = prefs.getInt(KEY_PREFERRED_ROUTE_ID, -1).takeIf { it > 0 }

            _state.update {
                it.copy(
                    isEqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, false),
                    bandsDb = bands,
                    preampDb = preamp,
                    activeAutoEqLabel = autoEqLabelFor(savedAutoEqLabel, bands, savedAutoEqBands),
                    isBassBoostEnabled = prefs.getBoolean(KEY_BASS_ENABLED, false),
                    bassBoostStrength = prefs.getInt(KEY_BASS_STRENGTH, 0).coerceIn(0, 1000),
                    isVirtualizerEnabled = prefs.getBoolean(KEY_VIRT_ENABLED, false),
                    virtualizerStrength = prefs.getInt(KEY_VIRT_STRENGTH, 0).coerceIn(0, 1000),
                    reverbPreset = reverb,
                    isLoudnessEnabled = prefs.getBoolean(KEY_LOUDNESS_ENABLED, false),
                    loudnessGainMb = prefs.getInt(KEY_LOUDNESS_GAIN, 0).coerceIn(0, 1000),
                    crossfadeEnabled = prefs.getBoolean(KEY_CROSSFADE_ENABLED, false),
                    crossfadeDurationSec = prefs.getInt(KEY_CROSSFADE_SEC, 5).coerceIn(1, 12)
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load audio effect preferences: ${e.message}")
        }
    }

    private fun savePreferences() {
        val ctx = context ?: return
        try {
            val curr = _state.value
            val arr = JSONArray()
            curr.bandsDb.forEach { arr.put(it.toDouble()) }
            val autoArr = JSONArray()
            savedAutoEqBands?.forEach { autoArr.put(it.toDouble()) }
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_EQ_ENABLED, curr.isEqEnabled)
                .putString(KEY_BANDS_DB, arr.toString())
                .putFloat(KEY_PREAMP_DB, curr.preampDb)
                .putString(KEY_AUTOEQ_LABEL, savedAutoEqLabel)
                .putString(KEY_AUTOEQ_BANDS, if (savedAutoEqBands != null) autoArr.toString() else null)
                .putBoolean(KEY_BASS_ENABLED, curr.isBassBoostEnabled)
                .putInt(KEY_BASS_STRENGTH, curr.bassBoostStrength)
                .putBoolean(KEY_VIRT_ENABLED, curr.isVirtualizerEnabled)
                .putInt(KEY_VIRT_STRENGTH, curr.virtualizerStrength)
                .putString(KEY_REVERB_PRESET, curr.reverbPreset.name)
                .putBoolean(KEY_LOUDNESS_ENABLED, curr.isLoudnessEnabled)
                .putInt(KEY_LOUDNESS_GAIN, curr.loudnessGainMb)
                .putBoolean(KEY_CROSSFADE_ENABLED, curr.crossfadeEnabled)
                .putInt(KEY_CROSSFADE_SEC, curr.crossfadeDurationSec)
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save audio effect preferences: ${e.message}")
        }
    }

    private fun parseFloatList(raw: String?): List<Float>? {
        if (raw.isNullOrBlank()) return null
        return try {
            val arr = JSONArray(raw)
            val list = MutableList(10) { idx ->
                if (idx < arr.length()) arr.optDouble(idx, 0.0).toFloat().coerceIn(-12f, 12f) else 0f
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun attachToAudioSession(sessionId: Int) {
        if (sessionId <= 0) return
        if (_state.value.audioSessionId == sessionId && (dynamicsProcessing != null || legacyEqualizer != null)) {
            applyCurrentEffectsToHardware()
            return
        }
        releaseHardwareEffects()
        _state.update { it.copy(audioSessionId = sessionId) }

        var eqAttached = false
        var backendLabel = "No active DSP"
        var errorMsg: String? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    1,
                    true, 10,
                    false, 0,
                    false, 0,
                    false
                ).build()
                val dp = DynamicsProcessing(0, sessionId, config)
                dynamicsProcessing = dp
                eqAttached = true
                backendLabel = "DynamicsProcessing 10-Band"
            } catch (t: Throwable) {
                Log.w(TAG, "DynamicsProcessing unavailable on session $sessionId: ${t.message}")
                errorMsg = t.message
            }
        }

        if (!eqAttached) {
            try {
                val eq = Equalizer(0, sessionId)
                legacyEqualizer = eq
                eqAttached = true
                backendLabel = "System ${eq.numberOfBands}-Band Equalizer"
                errorMsg = null
            } catch (t: Throwable) {
                Log.w(TAG, "System Equalizer unavailable on session $sessionId: ${t.message}")
                errorMsg = t.message
            }
        }

        try {
            bassBoost = BassBoost(0, sessionId)
        } catch (t: Throwable) {
            Log.d(TAG, "BassBoost unavailable: ${t.message}")
        }
        try {
            virtualizer = Virtualizer(0, sessionId)
        } catch (t: Throwable) {
            Log.d(TAG, "Virtualizer unavailable: ${t.message}")
        }
        try {
            loudnessEnhancer = LoudnessEnhancer(sessionId)
        } catch (t: Throwable) {
            Log.d(TAG, "LoudnessEnhancer unavailable: ${t.message}")
        }
        try {
            presetReverb = PresetReverb(0, sessionId)
        } catch (t: Throwable) {
            Log.d(TAG, "PresetReverb unavailable: ${t.message}")
        }

        _state.update {
            it.copy(
                activeBackendLabel = backendLabel,
                isHardwareSupported = eqAttached,
                isBassBoostSupported = bassBoost != null,
                isVirtualizerSupported = virtualizer != null,
                isLoudnessSupported = loudnessEnhancer != null,
                isReverbSupported = presetReverb != null,
                hardwareStatusMessage = errorMsg
            )
        }
        applyCurrentEffectsToHardware()
    }

    @Synchronized
    fun releaseHardwareEffects() {
        runCatching { dynamicsProcessing?.release() }
        dynamicsProcessing = null
        runCatching { legacyEqualizer?.release() }
        legacyEqualizer = null
        runCatching { bassBoost?.release() }
        bassBoost = null
        runCatching { virtualizer?.release() }
        virtualizer = null
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        runCatching { presetReverb?.release() }
        presetReverb = null
    }

    private fun applyCurrentEffectsToHardware() {
        val curr = _state.value

        // 1. 10-Band DynamicsProcessing (API 28+)
        dynamicsProcessing?.let { dp ->
            runCatching {
                dp.enabled = curr.isEqEnabled
                if (curr.isEqEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val channelCount = runCatching { dp.channelCount }.getOrDefault(1).coerceAtLeast(1)
                    for (ch in 0 until channelCount) {
                        dp.setInputGainAllChannelsTo(curr.preampDb)
                        for (i in EQUALIZER_BAND_FREQUENCIES_HZ.indices) {
                            val freqHz = EQUALIZER_BAND_FREQUENCIES_HZ[i]
                            val gainDb = curr.bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f)
                            val cutoff = if (i < EQUALIZER_BAND_FREQUENCIES_HZ.lastIndex) {
                                (freqHz + EQUALIZER_BAND_FREQUENCIES_HZ[i + 1]) / 2f
                            } else {
                                20000f
                            }
                            val band = DynamicsProcessing.EqBand(true, cutoff, gainDb)
                            dp.setPreEqBandAllChannelsTo(i, band)
                        }
                    }
                }
            }
        }

        // 2. Fallback Standard Android Equalizer
        legacyEqualizer?.let { eq ->
            runCatching {
                eq.enabled = curr.isEqEnabled
                if (curr.isEqEnabled) {
                    val range = eq.bandLevelRange
                    val minMb = range[0].toInt()
                    val maxMb = range[1].toInt()
                    val points = EQUALIZER_BAND_FREQUENCIES_HZ.zip(curr.bandsDb)
                    val numBands = eq.numberOfBands.toInt()
                    for (b in 0 until numBands) {
                        val centerHz = eq.getCenterFreq(b.toShort()) / 1000f
                        val interpolatedDb = AutoEqRepository.interpolateGainDb(centerHz, points) + (curr.preampDb * 0.25f)
                        val levelMb = (interpolatedDb * 100f).toInt().coerceIn(minMb, maxMb).toShort()
                        eq.setBandLevel(b.toShort(), levelMb)
                    }
                }
            }
        }

        // 3. Bass Boost
        bassBoost?.let { bb ->
            runCatching {
                bb.enabled = curr.isBassBoostEnabled && curr.bassBoostStrength > 0
                if (bb.strengthSupported && curr.isBassBoostEnabled) {
                    bb.setStrength(curr.bassBoostStrength.coerceIn(0, 1000).toShort())
                }
            }
        }

        // 4. Virtualizer
        virtualizer?.let { virt ->
            runCatching {
                virt.enabled = curr.isVirtualizerEnabled && curr.virtualizerStrength > 0
                if (virt.strengthSupported && curr.isVirtualizerEnabled) {
                    virt.setStrength(curr.virtualizerStrength.coerceIn(0, 1000).toShort())
                }
            }
        }

        // 5. Loudness Enhancer
        loudnessEnhancer?.let { le ->
            runCatching {
                val active = curr.isLoudnessEnabled && curr.loudnessGainMb > 0
                le.enabled = active
                if (curr.isLoudnessEnabled) {
                    le.setTargetGain(curr.loudnessGainMb.coerceIn(0, 1000))
                }
            }
        }

        // 6. Preset Reverb
        presetReverb?.let { rev ->
            runCatching {
                val active = curr.reverbPreset != ReverbEffectPreset.NONE
                rev.enabled = active
                if (active) {
                    rev.preset = curr.reverbPreset.androidPreset
                }
            }
        }
    }

    fun setEqEnabled(enabled: Boolean) {
        _state.update { it.copy(isEqEnabled = enabled) }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun setBands(bandsDb: List<Float>) {
        val normalized = List(10) { i -> bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f) }
        _state.update {
            it.copy(
                bandsDb = normalized,
                activeAutoEqLabel = autoEqLabelFor(savedAutoEqLabel, normalized, savedAutoEqBands)
            )
        }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun setPreamp(preampDb: Float) {
        val clamped = preampDb.coerceIn(-30f, 0f)
        _state.update { it.copy(preampDb = clamped) }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun applyPreset(preset: EqualizerPreset) {
        val normalized = List(10) { i -> preset.bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f) }
        _state.update {
            it.copy(
                isEqEnabled = true,
                bandsDb = normalized,
                preampDb = preset.preampDb.coerceIn(-30f, 0f),
                activeAutoEqLabel = null
            )
        }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun applyAutoEqProfile(profile: AutoEqProfile) {
        val normalized = List(10) { i -> profile.bandsDb.getOrElse(i) { 0f }.coerceIn(-12f, 12f) }
        savedAutoEqLabel = profile.displayLabel
        savedAutoEqBands = normalized
        _state.update {
            it.copy(
                isEqEnabled = true,
                bandsDb = normalized,
                preampDb = profile.preampDb.coerceIn(-30f, 0f),
                activeAutoEqLabel = profile.displayLabel
            )
        }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun resetEqualizer() {
        savedAutoEqLabel = null
        savedAutoEqBands = null
        _state.update {
            it.copy(
                bandsDb = List(10) { 0f },
                preampDb = 0f,
                activeAutoEqLabel = null
            )
        }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun setBassBoost(enabled: Boolean, strength: Int = _state.value.bassBoostStrength) {
        _state.update {
            it.copy(
                isBassBoostEnabled = enabled,
                bassBoostStrength = strength.coerceIn(0, 1000)
            )
        }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun setVirtualizer(enabled: Boolean, strength: Int = _state.value.virtualizerStrength) {
        _state.update {
            it.copy(
                isVirtualizerEnabled = enabled,
                virtualizerStrength = strength.coerceIn(0, 1000)
            )
        }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun setReverbPreset(preset: ReverbEffectPreset) {
        _state.update { it.copy(reverbPreset = preset) }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun setLoudnessEnhancer(enabled: Boolean, gainMb: Int = _state.value.loudnessGainMb) {
        _state.update {
            it.copy(
                isLoudnessEnabled = enabled,
                loudnessGainMb = gainMb.coerceIn(0, 1000)
            )
        }
        applyCurrentEffectsToHardware()
        savePreferences()
    }

    fun setCrossfade(enabled: Boolean, durationSec: Int = _state.value.crossfadeDurationSec) {
        _state.update {
            it.copy(
                crossfadeEnabled = enabled,
                crossfadeDurationSec = durationSec.coerceIn(1, 12)
            )
        }
        savePreferences()
    }

    fun refreshOutputDevices(): List<AudioOutputDevice> {
        registerAudioDeviceCallbackIfNeeded()
        val list = getAvailableOutputDevices()
        val currentPreferred = preferredRouteKey
        if (!currentPreferred.isNullOrBlank() && list.isNotEmpty() && list.none { it.stableRouteKey == currentPreferred }) {
            clearPreferredOutputRoute(reason = "Previous audio route unavailable; fell back automatically")
            val updated = getAvailableOutputDevices()
            _outputDevices.value = updated
            _musicVolumeFraction.value = getMusicStreamVolumeFraction()
            return updated
        }
        _outputDevices.value = list
        _musicVolumeFraction.value = getMusicStreamVolumeFraction()
        return list
    }

    fun getAvailableOutputDevices(): List<AudioOutputDevice> {
        val ctx = context ?: return emptyList()
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return emptyList()
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val descriptors = mutableListOf<RawAudioOutputDescriptor>()
            val activeCommId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { am.communicationDevice?.id }.getOrNull()
            } else null

            var activeRouterRouteId: String? = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    val router = MediaRouter2.getInstance(ctx)
                    val sysController = router.systemController
                    val selected = sysController.selectedRoutes.firstOrNull()
                    activeRouterRouteId = selected?.id
                    for (route in router.routes) {
                        val mappedType = mapMediaRoute2TypeToAudioDeviceType(route.type) ?: continue
                        val routeAddr = runCatching {
                            route.extras?.getString("android.media.route.extra.DEVICE_ADDRESS").orEmpty()
                        }.getOrDefault("")
                        descriptors.add(
                            RawAudioOutputDescriptor(
                                id = -(kotlin.math.abs(route.id.hashCode()).coerceAtLeast(1)),
                                deviceType = mappedType,
                                productName = route.name.toString(),
                                address = routeAddr,
                                routeId = route.id,
                                isMediaRouterRoute = true,
                                isActiveFromSystem = (selected != null && route.id == selected.id)
                            )
                        )
                    }
                }
            }

            for (dev in devices) {
                val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    runCatching { dev.address }.getOrDefault("")
                } else ""
                val isActiveHint = (activeCommId != null && dev.id == activeCommId)
                descriptors.add(
                    RawAudioOutputDescriptor(
                        id = dev.id,
                        deviceType = dev.type,
                        productName = dev.productName?.toString().orEmpty(),
                        address = addr,
                        routeId = "",
                        isMediaRouterRoute = false,
                        isActiveFromSystem = isActiveHint
                    )
                )
            }

            deduplicateAndBuildOutputDevices(
                rawDescriptors = descriptors,
                preferredRouteKey = preferredRouteKey,
                preferredDeviceId = preferredDeviceId,
                deviceModelName = Build.MODEL.orEmpty(),
                activeMediaRouterRouteId = activeRouterRouteId
            )
        } catch (e: Exception) {
            Log.d(TAG, "Unable to query audio devices: ${e.message}")
            emptyList()
        }
    }

    private fun mapMediaRoute2TypeToAudioDeviceType(routeType: Int): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return when (routeType) {
            android.media.MediaRoute2Info.TYPE_BUILTIN_SPEAKER -> AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            android.media.MediaRoute2Info.TYPE_WIRED_HEADSET -> AudioDeviceInfo.TYPE_WIRED_HEADSET
            android.media.MediaRoute2Info.TYPE_WIRED_HEADPHONES -> AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            android.media.MediaRoute2Info.TYPE_BLUETOOTH_A2DP -> AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            android.media.MediaRoute2Info.TYPE_BLE_HEADSET -> AudioDeviceInfo.TYPE_BLE_HEADSET
            android.media.MediaRoute2Info.TYPE_USB_DEVICE -> AudioDeviceInfo.TYPE_USB_DEVICE
            android.media.MediaRoute2Info.TYPE_USB_HEADSET -> AudioDeviceInfo.TYPE_USB_HEADSET
            android.media.MediaRoute2Info.TYPE_USB_ACCESSORY -> AudioDeviceInfo.TYPE_USB_ACCESSORY
            android.media.MediaRoute2Info.TYPE_HDMI -> AudioDeviceInfo.TYPE_HDMI
            android.media.MediaRoute2Info.TYPE_HDMI_ARC -> AudioDeviceInfo.TYPE_HDMI_ARC
            else -> null
        }
    }

    fun resolveAudioDeviceInfo(device: AudioOutputDevice): AudioDeviceInfo? {
        val ctx = context ?: return null
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return null
        val candidateIds = (listOf(device.id) + device.alternateDeviceIds).filter { it > 0 }
        // First match by primary AudioDeviceInfo.id (preferring A2DP/BLE/speaker/wired over SCO)
        for (targetId in candidateIds) {
            val exact = outputs.firstOrNull { it.id == targetId }
            if (exact != null && exact.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                return exact
            }
        }
        // Fallback: match by category + normalized address/productName (skipping SCO if A2DP exists)
        val cleanAddr = normalizeHardwareAddress(device.hardwareAddress)
        if (cleanAddr.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outputs.filter { normalizeHardwareAddress(runCatching { it.address }.getOrDefault("")) == cleanAddr }
                .maxByOrNull { mediaProfilePriority(it.type) }
                ?.let { return it }
        }
        return when (device.routeCategory) {
            AudioOutputRouteCategory.PHONE_SPEAKER ->
                outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            AudioOutputRouteCategory.BLUETOOTH ->
                outputs.filter {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                        it.type == AudioDeviceInfo.TYPE_HEARING_AID
                }.firstOrNull {
                    it.productName?.toString()?.trim()?.equals(device.name, ignoreCase = true) == true
                } ?: outputs.firstOrNull { it.id == device.id }
            AudioOutputRouteCategory.WIRED_HEADSET ->
                outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
            AudioOutputRouteCategory.USB_AUDIO ->
                outputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
                }
            AudioOutputRouteCategory.HDMI_OR_EXTERNAL ->
                outputs.firstOrNull { it.id == device.id }
        }
    }

    fun resolvePreferredAudioDeviceInfo(): AudioDeviceInfo? {
        val currentPreferredKey = preferredRouteKey ?: return null
        val devices = getAvailableOutputDevices()
        val matched = devices.firstOrNull { it.stableRouteKey == currentPreferredKey }
            ?: devices.firstOrNull { preferredDeviceId != null && (it.id == preferredDeviceId || preferredDeviceId in it.alternateDeviceIds) }
            ?: return null
        return resolveAudioDeviceInfo(matched)
    }

    fun persistSelectedOutputRoute(device: AudioOutputDevice, statusMessage: String? = null) {
        preferredRouteKey = device.stableRouteKey
        preferredDeviceId = device.id.takeIf { it > 0 }
        context?.let { ctx ->
            runCatching {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(KEY_PREFERRED_ROUTE_KEY, preferredRouteKey)
                    .putInt(KEY_PREFERRED_ROUTE_ID, preferredDeviceId ?: -1)
                    .apply()
            }
        }
        _routeStatusMessage.value = statusMessage
        _outputDevices.value = getAvailableOutputDevices()
        _musicVolumeFraction.value = getMusicStreamVolumeFraction()
    }

    fun clearPreferredOutputRoute(reason: String? = null) {
        preferredRouteKey = null
        preferredDeviceId = null
        context?.let { ctx ->
            runCatching {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .remove(KEY_PREFERRED_ROUTE_KEY)
                    .remove(KEY_PREFERRED_ROUTE_ID)
                    .apply()
            }
        }
        _routeStatusMessage.value = reason
        _outputDevices.value = getAvailableOutputDevices()
        _musicVolumeFraction.value = getMusicStreamVolumeFraction()
    }

    fun reportRouteSelectionError(message: String) {
        _routeStatusMessage.value = message
    }

    fun openSystemMediaOutputPicker(ctx: Context): Boolean {
        val packageManager = ctx.packageManager
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(
                    Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").apply {
                        setPackage("com.android.systemui")
                        putExtra("package_name", ctx.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(
                    Intent(Settings.Panel.ACTION_VOLUME).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
            add(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            add(
                Intent(Settings.ACTION_SOUND_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
        for (intent in candidates) {
            if (intent.resolveActivity(packageManager) != null) {
                return runCatching {
                    ctx.startActivity(intent)
                    true
                }.getOrDefault(false)
            }
        }
        return false
    }

    fun getMusicStreamVolumeFraction(): Float {
        val ctx = context ?: return 0.7f
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val curr = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val frac = (curr.toFloat() / max).coerceIn(0f, 1f)
            _musicVolumeFraction.value = frac
            frac
        } catch (_: Exception) {
            0.7f
        }
    }

    fun setMusicStreamVolumeFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        _musicVolumeFraction.value = clamped
        val ctx = context ?: return
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = (clamped * max).toInt().coerceIn(0, max)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            _musicVolumeFraction.value = getMusicStreamVolumeFraction()
        } catch (_: Exception) {}
    }
}
