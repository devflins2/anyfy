/*
 * Copyright (C) 2024-2026 maxrave-dev (SimpMusic)
 * Ported to Anyfy under GNU General Public License v3.0 (GPL-3.0)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.example.service.simpmusic.extractor

import android.content.Context
import android.util.Log
import com.example.service.integrations.StreamException
import com.example.service.integrations.YouTubeService
import com.example.service.integrations.YouTubeStreamHeaders
import com.example.service.integrations.ytmusic.YtAccountManager
import com.example.service.simpmusic.ITAG
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dev.maxrave.pipepipe.extractor.NewPipe
import dev.maxrave.pipepipe.extractor.ServiceList
import dev.maxrave.pipepipe.extractor.services.youtube.YoutubeApiDecoder
import dev.maxrave.pipepipe.extractor.stream.StreamInfo
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe as BraveNewPipe
import org.schabi.newpipe.extractor.ServiceList as BraveServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo as BraveStreamInfo

private const val TAG = "SimpMusicExtractor"
private const val LOCAL_TIER = "local"
private const val REMOTE_TIER = "pipepipe.dev"

data class ResolvedStreamCandidate(
    val itag: Int,
    val url: String,
    val mimeType: String = "",
    val codec: String = "",
    val bitrateBps: Int = 0,
    val source: String = "",
    val headers: Map<String, String> = emptyMap()
)

data class ExtractionOutcome(
    val candidates: List<ResolvedStreamCandidate> = emptyList(),
    val source: String = "none",
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val isRecoverable: Boolean = true
)

/**
 * Multi-tier deterministic on-device YouTube audio extractor:
 * 1. PipePipe + QuickJS local cipher solver (audioStreams only)
 * 2. PipePipe + pipepipe.dev remote cipher solver
 * 3. Direct InnerTube /player audio clients (ANDROID_VR / IOS / authenticated ANDROID_MUSIC)
 * 4. On-device yt-dlp (youtubedl-android Python runtime)
 * 5. BravePipe audio fallback
 */
class SimpMusicExtractor(
    private val baseClient: OkHttpClient = OkHttpClient(),
    private val ytDlpFetcher: ((videoId: String, cookieFilePath: String?) -> Result<List<ResolvedStreamCandidate>>)? = null
) {
    private val newPipeDownloader = NewPipeDownloaderImpl(proxy = null, baseClient = baseClient)
    private val braveNewPipeDownloader = BraveNewPipeDownloaderImpl(proxy = null, baseClient = baseClient)
    private val faradayDecoder = FaradayJsDecoder(baseClient)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var isInitialized = false

    @Volatile
    private var isYoutubeDlInitialized = false

    @Volatile
    var lastSource: String = "none"
        private set

    @Volatile
    var lastErrorCode: String? = null
        private set

    @Volatile
    var lastErrorMessage: String? = null
        private set

    fun setContext(context: Context?) {
        appContext = context?.applicationContext
    }

    fun init() {
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            try {
                NewPipe.init(newPipeDownloader)
                BraveNewPipe.init(braveNewPipeDownloader)
                YoutubeApiDecoder.setLocalDecoder(faradayDecoder)
                isInitialized = true
                Log.i(TAG, "SimpMusicExtractor initialized successfully")
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to initialize SimpMusicExtractor: ${e.message}", e)
            }
        }
    }

    fun logIn(cookie: String?) {
        try {
            ServiceList.YouTube.tokens = cookie ?: ""
            Log.d(TAG, "YouTube tokens updated (cookie present=${!cookie.isNullOrBlank()})")
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to set YouTube tokens: ${e.message}")
        }
    }

    /**
     * Backward-compatible stream list API returning validated audio (itag -> url) pairs.
     */
    fun resolveStreams(videoId: String): List<Pair<Int, String>> {
        return resolveStreamsDetailed(videoId).candidates.map { it.itag to it.url }
    }

    /**
     * Full multi-tier audio resolution returning ordered playable audio candidates or honest failure details.
     */
    fun resolveStreamsDetailed(videoId: String): ExtractionOutcome {
        init()
        var bestFailureCode: String? = null
        var bestFailureReason: String? = null
        var sawUnrecoverableUnavailable = false

        fun recordFailure(error: Throwable?) {
            val raw = error?.message?.trim().orEmpty()
            if (raw.isBlank()) return
            val low = raw.lowercase()
            when {
                low.contains("video is unavailable") || low.contains("video unavailable") ||
                    low.contains("private video") || low.contains("has been removed") -> {
                    if (bestFailureCode == null) {
                        bestFailureCode = StreamException.VIDEO_UNAVAILABLE
                        bestFailureReason = raw
                    }
                    sawUnrecoverableUnavailable = true
                }
                low.contains("confirm you") || low.contains("not a bot") ||
                    low.contains("login_required") || low.contains("sign in") ||
                    low.contains("age") -> {
                    bestFailureCode = StreamException.EXTRACTION_FAILURE
                    bestFailureReason = raw
                    sawUnrecoverableUnavailable = false
                }
                low.contains("timeout") || low.contains("timed out") ||
                    low.contains("unable to resolve host") || low.contains("failed to connect") -> {
                    if (bestFailureCode == null) {
                        bestFailureCode = StreamException.NETWORK_TIMEOUT
                        bestFailureReason = raw
                    }
                }
                else -> {
                    if (bestFailureReason == null) {
                        bestFailureCode = StreamException.EXTRACTION_FAILURE
                        bestFailureReason = raw
                    }
                }
            }
        }

        // Tier 1 — PipePipe with local QuickJS Faraday solver
        YoutubeApiDecoder.setLocalDecoder(faradayDecoder)
        val tier1Result = pipePipeAudioStreams(videoId, LOCAL_TIER)
        val tier1 = tier1Result.getOrNull()
        if (!tier1.isNullOrEmpty()) {
            val src = "PipePipe · ${faradayDecoder.lastOutcomeLabel}"
            lastSource = src
            lastErrorCode = null
            lastErrorMessage = null
            return ExtractionOutcome(candidates = tier1, source = src)
        } else {
            recordFailure(tier1Result.exceptionOrNull())
        }

        // Tier 2 — PipePipe with remote solver (api.pipepipe.dev)
        YoutubeApiDecoder.setLocalDecoder(null)
        val tier2Result = pipePipeAudioStreams(videoId, REMOTE_TIER)
        val tier2 = tier2Result.getOrNull()
        if (!tier2.isNullOrEmpty()) {
            val src = "PipePipe · $REMOTE_TIER"
            lastSource = src
            lastErrorCode = null
            lastErrorMessage = null
            return ExtractionOutcome(candidates = tier2, source = src)
        } else {
            recordFailure(tier2Result.exceptionOrNull())
        }

        // Tier 3 — Direct InnerTube /player audio clients (ANDROID_VR, IOS, authenticated ANDROID_MUSIC)
        val tier3Result = innerTubeDirectAudioStreams(videoId)
        val tier3 = tier3Result.getOrNull()
        if (!tier3.isNullOrEmpty()) {
            val src = "InnerTube Direct"
            lastSource = src
            lastErrorCode = null
            lastErrorMessage = null
            return ExtractionOutcome(candidates = tier3, source = src)
        } else {
            recordFailure(tier3Result.exceptionOrNull())
        }

        // Tier 4 — On-device yt-dlp (youtubedl-android Python runtime)
        val tier4Result = ytDlpAudioStreams(videoId)
        val tier4 = tier4Result.getOrNull()
        if (!tier4.isNullOrEmpty()) {
            val src = "On-Device yt-dlp"
            lastSource = src
            lastErrorCode = null
            lastErrorMessage = null
            return ExtractionOutcome(candidates = tier4, source = src)
        } else {
            recordFailure(tier4Result.exceptionOrNull())
        }

        // Tier 5 — BravePipe fallback (audioStreams only)
        val tier5Result = braveAudioStreams(videoId)
        val tier5 = tier5Result.getOrNull()
        if (!tier5.isNullOrEmpty()) {
            val src = "BravePipe"
            lastSource = src
            lastErrorCode = null
            lastErrorMessage = null
            return ExtractionOutcome(candidates = tier5, source = src)
        } else {
            recordFailure(tier5Result.exceptionOrNull())
        }

        val finalCode = bestFailureCode ?: StreamException.EXTRACTION_FAILURE
        val finalMsg = formatFailureMessage(videoId, finalCode, bestFailureReason)
        lastSource = "Extraction Failed"
        lastErrorCode = finalCode
        lastErrorMessage = finalMsg
        return ExtractionOutcome(
            candidates = emptyList(),
            source = "Extraction Failed",
            errorCode = finalCode,
            errorMessage = finalMsg,
            isRecoverable = !sawUnrecoverableUnavailable || finalCode != StreamException.VIDEO_UNAVAILABLE
        )
    }

    private fun pipePipeAudioStreams(
        videoId: String,
        tier: String,
    ): Result<List<ResolvedStreamCandidate>> {
        return try {
            val streamInfo =
                StreamInfo.getInfo(ServiceList.YouTube, "https://music.youtube.com/watch?v=$videoId")
            val candidates = streamInfo.audioStreams.mapNotNull { stream ->
                val itag = stream.itagItem?.id ?: return@mapNotNull null
                val url = stream.content?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return@mapNotNull null
                if (ITAG.isVideoOnlyItag(itag) || YouTubeService.isAudioPreviewUrl(url)) return@mapNotNull null
                val mime = stream.format?.mimeType.orEmpty()
                if (mime.isNotBlank() && !mime.contains("audio", ignoreCase = true)) return@mapNotNull null
                ResolvedStreamCandidate(
                    itag = itag,
                    url = url,
                    mimeType = mime.ifBlank { defaultMimeForItag(itag) },
                    codec = stream.codec.orEmpty().ifBlank { defaultCodecForItag(itag) },
                    bitrateBps = stream.averageBitrate.coerceAtLeast(0),
                    source = "PipePipe[$tier]",
                    headers = YouTubeStreamHeaders.buildRequestHeadersForUrl(url)
                )
            }
            val pairs = candidates.map { it.itag to it.url }
            if (!pairs.hasPlayableAudioItags() && candidates.isEmpty()) {
                return Result.failure(IllegalStateException("No compatible audio streams in PipePipe[$tier]"))
            }
            if (!pairs.headCheckPlayableAudioStream()) {
                if (tier == LOCAL_TIER) faradayDecoder.invalidate()
                return Result.failure(IllegalStateException("PipePipe[$tier] audio stream probe returned non-2xx"))
            }
            Log.d(TAG, "extract source=PipePipe[$tier] audioItags=${candidates.map { it.itag }} for $videoId")
            Result.success(candidates)
        } catch (e: Throwable) {
            Log.w(TAG, "PipePipe[$tier] extractor failed for $videoId: ${e.message}")
            Result.failure(e)
        }
    }

    private fun innerTubeDirectAudioStreams(videoId: String): Result<List<ResolvedStreamCandidate>> {
        val cookieString = runCatching {
            appContext?.let { YtAccountManager.getInstance(it).activeAccount.value?.cookie }
        }.getOrNull().orEmpty()

        data class InnerTubeProfile(
            val name: String,
            val endpoint: String,
            val clientJson: JSONObject,
            val userAgent: String,
            val sendCookie: Boolean
        )

        val profiles = buildList {
            if (cookieString.isNotBlank()) {
                add(
                    InnerTubeProfile(
                        name = "ANDROID_MUSIC_AUTH",
                        endpoint = "https://music.youtube.com/youtubei/v1/player",
                        clientJson = JSONObject()
                            .put("clientName", "ANDROID_MUSIC")
                            .put("clientVersion", "7.27.52")
                            .put("androidSdkVersion", 30)
                            .put("hl", "en")
                            .put("gl", "US"),
                        userAgent = YouTubeStreamHeaders.USER_AGENT_ANDROID_MUSIC,
                        sendCookie = true
                    )
                )
            }
            add(
                InnerTubeProfile(
                    name = "ANDROID_VR",
                    endpoint = "https://www.youtube.com/youtubei/v1/player",
                    clientJson = JSONObject()
                        .put("clientName", "ANDROID_VR")
                        .put("clientVersion", "1.60.19")
                        .put("deviceMake", "Oculus")
                        .put("deviceModel", "Quest 3")
                        .put("osVersion", "12")
                        .put("androidSdkVersion", 32)
                        .put("hl", "en")
                        .put("gl", "US"),
                    userAgent = YouTubeStreamHeaders.USER_AGENT_ANDROID_VR,
                    sendCookie = false
                )
            )
            add(
                InnerTubeProfile(
                    name = "IOS",
                    endpoint = "https://www.youtube.com/youtubei/v1/player",
                    clientJson = JSONObject()
                        .put("clientName", "IOS")
                        .put("clientVersion", "20.10.4")
                        .put("deviceModel", "iPhone16,2")
                        .put("osVersion", "18.1.0.22B83")
                        .put("hl", "en")
                        .put("gl", "US"),
                    userAgent = YouTubeStreamHeaders.USER_AGENT_IOS,
                    sendCookie = false
                )
            )
        }

        var lastErr: Throwable? = null
        val jsonType = "application/json; charset=utf-8".toMediaType()

        for (profile in profiles) {
            try {
                val payload = JSONObject()
                    .put("videoId", videoId)
                    .put("context", JSONObject().put("client", profile.clientJson))
                    .toString()

                val reqBuilder = Request.Builder()
                    .url(profile.endpoint)
                    .post(payload.toRequestBody(jsonType))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", profile.userAgent)
                if (profile.sendCookie && cookieString.isNotBlank()) {
                    reqBuilder.header("Cookie", cookieString)
                    reqBuilder.header("Origin", "https://music.youtube.com")
                }

                baseClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        lastErr = IllegalStateException("HTTP ${resp.code} from ${profile.name}")
                        return@use
                    }
                    val bodyStr = resp.body?.string().orEmpty()
                    if (bodyStr.isBlank()) return@use
                    val json = JSONObject(bodyStr)
                    val playability = json.optJSONObject("playabilityStatus")
                    val status = playability?.optString("status").orEmpty()
                    val reason = playability?.optString("reason").orEmpty()
                    if (status != "OK" && status.isNotBlank()) {
                        lastErr = IllegalStateException(reason.ifBlank { status })
                        return@use
                    }

                    val formats = json.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
                        ?: JSONArray()
                    val list = mutableListOf<ResolvedStreamCandidate>()
                    for (i in 0 until formats.length()) {
                        val fmt = formats.optJSONObject(i) ?: continue
                        val mime = fmt.optString("mimeType")
                        val itag = fmt.optInt("itag", -1)
                        val streamUrl = fmt.optString("url")
                        if (!mime.contains("audio", ignoreCase = true)) continue
                        if (streamUrl.isBlank() || !streamUrl.startsWith("http", ignoreCase = true)) continue
                        if (ITAG.isVideoOnlyItag(itag) || YouTubeService.isAudioPreviewUrl(streamUrl)) continue
                        val codecMatch = Regex("""codecs="([^"]+)"""").find(mime)?.groupValues?.get(1).orEmpty()
                        list.add(
                            ResolvedStreamCandidate(
                                itag = itag,
                                url = streamUrl,
                                mimeType = mime,
                                codec = codecMatch.ifBlank { defaultCodecForItag(itag) },
                                bitrateBps = fmt.optInt("bitrate", 0),
                                source = "InnerTube[${profile.name}]",
                                headers = YouTubeStreamHeaders.buildRequestHeadersForUrl(streamUrl)
                            )
                        )
                    }
                    if (list.isNotEmpty() && list.map { it.itag to it.url }.headCheckPlayableAudioStream()) {
                        Log.d(TAG, "extract source=InnerTube[${profile.name}] audioItags=${list.map { it.itag }} for $videoId")
                        return Result.success(list)
                    }
                }
            } catch (t: Throwable) {
                lastErr = t
                Log.w(TAG, "InnerTube[${profile.name}] failed for $videoId: ${t.message}")
            }
        }
        return Result.failure(lastErr ?: IllegalStateException("No playable audio streams from InnerTube"))
    }

    private fun ytDlpAudioStreams(videoId: String): Result<List<ResolvedStreamCandidate>> {
        val ctx = appContext
        val cookieFile = runCatching { ctx?.let { YtAccountManager.getInstance(it).getCookieFile() } }.getOrNull()

        ytDlpFetcher?.let { custom ->
            return custom(videoId, cookieFile?.absolutePath)
        }

        if (ctx == null) {
            return Result.failure(IllegalStateException("yt-dlp skipped: Android Context not bound"))
        }

        return try {
            ensureYoutubeDlInitialized(ctx)
            fun runYtDlp(forceIpv4: Boolean): Result<List<ResolvedStreamCandidate>> {
                val request = YoutubeDLRequest("https://www.youtube.com/watch?v=$videoId").apply {
                    addOption("--dump-single-json")
                    addOption("--no-playlist")
                    addOption("--skip-download")
                    addOption("--no-warnings")
                    addOption("--socket-timeout", if (forceIpv4) "15" else "12")
                    addOption("-f", "140/251/bestaudio[ext=m4a]/bestaudio[ext=webm]/bestaudio")
                    if (forceIpv4) {
                        addOption("--force-ipv4")
                    }
                    if (cookieFile != null && cookieFile.exists()) {
                        addOption("--cookies", cookieFile.absolutePath)
                    }
                }
                val response = YoutubeDL.getInstance().execute(request, null)
                val stdout = response.out?.trim().orEmpty()
                if (stdout.isBlank()) {
                    val errText = response.err?.trim().orEmpty()
                    return Result.failure(IllegalStateException(errText.ifBlank { "yt-dlp returned empty output" }))
                }
                val parsed = parseYtDlpJsonOutput(stdout)
                return if (parsed.isEmpty()) {
                    Result.failure(IllegalStateException("yt-dlp found no compatible audio-only formats"))
                } else {
                    Log.d(TAG, "extract source=On-Device yt-dlp (forceIpv4=$forceIpv4) audioItags=${parsed.map { it.itag }} for $videoId")
                    Result.success(parsed)
                }
            }

            val primary = runCatching { runYtDlp(forceIpv4 = false) }.getOrElse { Result.failure(it) }
            if (primary.isSuccess) return primary

            val errMsg = primary.exceptionOrNull()?.message.orEmpty().lowercase()
            val shouldRetryIpv4 = errMsg.contains("timed out") ||
                errMsg.contains("timeout") ||
                errMsg.contains("connection") ||
                errMsg.contains("network") ||
                errMsg.contains("403") ||
                errMsg.contains("unable to download") ||
                errMsg.contains("urlopen error")
            if (shouldRetryIpv4) {
                Log.w(TAG, "Primary yt-dlp failed on network/403 ($errMsg); retrying on-device with --force-ipv4")
                val ipv4Retry = runCatching { runYtDlp(forceIpv4 = true) }.getOrElse { Result.failure(it) }
                if (ipv4Retry.isSuccess) return ipv4Retry
            }
            primary
        } catch (t: Throwable) {
            Log.w(TAG, "On-Device yt-dlp failed for $videoId: ${t.message}")
            Result.failure(t)
        }
    }

    private fun ensureYoutubeDlInitialized(ctx: Context) {
        if (isYoutubeDlInitialized) return
        synchronized(this) {
            if (isYoutubeDlInitialized) return
            YoutubeDL.getInstance().init(ctx.applicationContext)
            isYoutubeDlInitialized = true
        }
    }

    private fun braveAudioStreams(videoId: String): Result<List<ResolvedStreamCandidate>> {
        return try {
            val streamInfo =
                BraveStreamInfo.getInfo(BraveServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
            val candidates = streamInfo.audioStreams.mapNotNull { stream ->
                val itag = stream.itagItem?.id ?: return@mapNotNull null
                val url = stream.content?.takeIf { it.startsWith("http", ignoreCase = true) } ?: return@mapNotNull null
                if (ITAG.isVideoOnlyItag(itag) || YouTubeService.isAudioPreviewUrl(url)) return@mapNotNull null
                val mime = stream.format?.mimeType.orEmpty()
                ResolvedStreamCandidate(
                    itag = itag,
                    url = url,
                    mimeType = mime.ifBlank { defaultMimeForItag(itag) },
                    codec = stream.codec.orEmpty().ifBlank { defaultCodecForItag(itag) },
                    bitrateBps = stream.averageBitrate.coerceAtLeast(0),
                    source = "BravePipe",
                    headers = YouTubeStreamHeaders.buildRequestHeadersForUrl(url)
                )
            }
            if (candidates.isEmpty()) {
                Result.failure(IllegalStateException("No compatible audio streams in BravePipe"))
            } else {
                Log.d(TAG, "extract source=BravePipe audioItags=${candidates.map { it.itag }} for $videoId")
                Result.success(candidates)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "BravePipe extractor failed for $videoId: ${e.message}")
            Result.failure(e)
        }
    }

    companion object {
        internal fun parseYtDlpJsonOutput(jsonText: String): List<ResolvedStreamCandidate> {
            val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return emptyList()
            val results = mutableListOf<ResolvedStreamCandidate>()
            val seenUrls = HashSet<String>()

            fun extractHeaders(obj: JSONObject?): Map<String, String> {
                val hObj = obj?.optJSONObject("http_headers") ?: return emptyMap()
                val map = mutableMapOf<String, String>()
                val keys = hObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = hObj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) map[k] = v
                }
                return map
            }

            fun isSupportedAudioCodec(acodec: String, ext: String): Boolean {
                val ac = acodec.lowercase()
                val ex = ext.lowercase()
                if (ac == "none") return false
                if (ac.contains("opus") || ac.contains("mp4a") || ac.contains("aac") || ac.contains("vorbis") || ac.contains("mp3") || ac.contains("flac")) {
                    return true
                }
                return (ac.isBlank() || ac == "unknown") && ex in setOf("m4a", "mp4", "webm", "opus", "aac", "mp3", "ogg")
            }

            val formatsArr = root.optJSONArray("formats")
            if (formatsArr != null) {
                for (i in 0 until formatsArr.length()) {
                    val fmt = formatsArr.optJSONObject(i) ?: continue
                    val url = fmt.optString("url")
                    if (!url.startsWith("http", ignoreCase = true)) continue
                    val acodec = fmt.optString("acodec")
                    val vcodec = fmt.optString("vcodec", "none")
                    val ext = fmt.optString("ext")
                    // Strict audio-only validation: reject video-only streams
                    if (acodec.equals("none", ignoreCase = true)) continue
                    if (vcodec.isNotBlank() && !vcodec.equals("none", ignoreCase = true)) continue
                    if (!isSupportedAudioCodec(acodec, ext)) continue

                    val itag = fmt.optString("format_id").toIntOrNull() ?: defaultItagForCodec(acodec, ext)
                    if (ITAG.isVideoOnlyItag(itag)) continue
                    if (seenUrls.add(url)) {
                        val abr = (fmt.optDouble("abr", 0.0) * 1000.0).toInt().coerceAtLeast(0)
                        val headers = extractHeaders(fmt).ifEmpty {
                            YouTubeStreamHeaders.buildRequestHeadersForUrl(url)
                        }
                        results.add(
                            ResolvedStreamCandidate(
                                itag = itag,
                                url = url,
                                mimeType = defaultMimeForItag(itag, ext),
                                codec = acodec.ifBlank { defaultCodecForItag(itag) },
                                bitrateBps = abr,
                                source = "On-Device yt-dlp",
                                headers = headers
                            )
                        )
                    }
                }
            }

            // Also inspect top-level selected format if present and audio-only
            val topUrl = root.optString("url")
            val topAcodec = root.optString("acodec")
            val topVcodec = root.optString("vcodec", "none")
            val topExt = root.optString("ext")
            if (topUrl.startsWith("http", ignoreCase = true) &&
                !topAcodec.equals("none", ignoreCase = true) &&
                (topVcodec.isBlank() || topVcodec.equals("none", ignoreCase = true)) &&
                isSupportedAudioCodec(topAcodec, topExt) &&
                seenUrls.add(topUrl)
            ) {
                val itag = root.optString("format_id").toIntOrNull() ?: defaultItagForCodec(topAcodec, topExt)
                if (!ITAG.isVideoOnlyItag(itag)) {
                    results.add(
                        ResolvedStreamCandidate(
                            itag = itag,
                            url = topUrl,
                            mimeType = defaultMimeForItag(itag, topExt),
                            codec = topAcodec.ifBlank { defaultCodecForItag(itag) },
                            bitrateBps = (root.optDouble("abr", 0.0) * 1000.0).toInt().coerceAtLeast(0),
                            source = "On-Device yt-dlp",
                            headers = extractHeaders(root).ifEmpty { YouTubeStreamHeaders.buildRequestHeadersForUrl(topUrl) }
                        )
                    )
                }
            }
            return results
        }

        private fun defaultItagForCodec(acodec: String, ext: String): Int {
            val lowA = acodec.lowercase()
            val lowE = ext.lowercase()
            return when {
                lowA.contains("opus") || lowE == "webm" || lowE == "opus" -> ITAG.AUDIO_OPUS_MEDIUM
                else -> ITAG.AUDIO_AAC_MEDIUM
            }
        }

        private fun defaultMimeForItag(itag: Int, ext: String = ""): String = when (itag) {
            ITAG.AUDIO_OPUS_LOWEST, ITAG.AUDIO_OPUS_LOW, ITAG.AUDIO_OPUS_MEDIUM, ITAG.AUDIO_OPUS_HIGH -> "audio/webm"
            ITAG.AUDIO_AAC_LOW, ITAG.AUDIO_AAC_MEDIUM, ITAG.AUDIO_AAC_HIGH -> "audio/mp4"
            else -> if (ext.equals("webm", true) || ext.equals("opus", true)) "audio/webm" else "audio/mp4"
        }

        private fun defaultCodecForItag(itag: Int): String = when (itag) {
            ITAG.AUDIO_OPUS_LOWEST, ITAG.AUDIO_OPUS_LOW, ITAG.AUDIO_OPUS_MEDIUM, ITAG.AUDIO_OPUS_HIGH -> "opus"
            else -> "mp4a.40.2"
        }

        internal fun formatFailureMessage(videoId: String, code: String, detail: String?): String {
            val cleanDetail = detail?.trim().orEmpty()
            return when (code) {
                StreamException.VIDEO_UNAVAILABLE ->
                    if (cleanDetail.isNotBlank()) "Track unavailable on YouTube ($videoId): $cleanDetail"
                    else "Track unavailable or removed on YouTube ($videoId)."
                StreamException.NETWORK_TIMEOUT ->
                    "Network timed out while extracting $videoId. Check connection and tap Retry."
                else ->
                    if (cleanDetail.contains("bot", ignoreCase = true) || cleanDetail.contains("sign in", ignoreCase = true)) {
                        "YouTube requires sign-in to verify playback ($videoId). Sign in via Settings -> YouTube Music or tap Retry."
                    } else if (cleanDetail.isNotBlank()) {
                        "Audio extraction failed for $videoId: $cleanDetail"
                    } else {
                        "Extractor returned no playable audio streams for $videoId"
                    }
            }
        }
    }
}
