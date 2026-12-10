/*
 * Copyright (C) 2024-2026 maxrave-dev (SimpMusic)
 * Ported to Anyfy under GNU General Public License v3.0 (GPL-3.0)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.example.service.simpmusic.repository

import android.content.Context
import android.util.Log
import com.example.service.integrations.StreamException
import com.example.service.integrations.YouTubeService
import com.example.service.integrations.YouTubeStreamHeaders
import com.example.service.simpmusic.ITAG
import com.example.service.simpmusic.StreamQualityPrefs
import com.example.service.simpmusic.extractor.ResolvedStreamCandidate
import com.example.service.simpmusic.extractor.SimpMusicExtractor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val TAG = "SimpMusicStreamRepo"
private const val MAX_FORMAT_CACHE_ENTRIES = 64

data class StreamFormat(
    val videoId: String,
    val itag: Int,
    val audioUrl: String,
    val expiredTimeMs: Long,
    val source: String,
    val cachedAtMs: Long = System.currentTimeMillis(),
    val codec: String = "",
    val mimeType: String = "",
    val headers: Map<String, String> = emptyMap(),
    val alternativeCandidates: List<ResolvedStreamCandidate> = emptyList()
)

/**
 * Manages multi-tier audio stream resolution, bounded validated format caching,
 * duplicate extraction coalescing, and ordered fallback across compatible audio formats.
 */
class SimpMusicStreamRepository(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
    private val extractor: SimpMusicExtractor = SimpMusicExtractor(client),
    private val urlProbeOverride: ((String, Map<String, String>) -> Boolean)? = null
) {
    private val formatCache = ConcurrentHashMap<String, StreamFormat>()
    private val inFlightRequests = ConcurrentHashMap<String, CompletableDeferred<Result<StreamFormat>>>()

    // YouTube URLs typically expire in 6 hours (21600s). We default to 5.5 hours to be safe.
    private val DEFAULT_TTL_MS = 5 * 60 * 60 * 1000L + 30 * 60 * 1000L

    fun setContext(context: Context?) {
        extractor.setContext(context)
    }

    fun logIn(cookie: String?) {
        extractor.logIn(cookie)
    }

    fun getLastSource(): String = extractor.lastSource

    fun isCached(videoId: String): Boolean {
        val now = System.currentTimeMillis()
        val qualityPref = StreamQualityPrefs.quality.value
        val key = "${videoId}_${qualityPref.name}"
        val format = formatCache[key] ?: formatCache.entries.firstOrNull { it.value.videoId == videoId }?.value ?: return false
        if (now >= format.expiredTimeMs || YouTubeService.isStreamUrlExpired(format.audioUrl)) {
            formatCache.entries.removeIf { it.value.videoId == videoId }
            return false
        }
        return true
    }

    /**
     * Proactively checks whether the given stream URL is rejected (HTTP 403 or 4xx) by YouTube CDN
     * using matched client headers and lightweight byte-range probing.
     */
    fun is403Url(url: String, customHeaders: Map<String, String> = emptyMap()): Boolean {
        urlProbeOverride?.let { return !it(url, customHeaders) }
        return runCatching {
            val resolvedHeaders = customHeaders.ifEmpty { YouTubeStreamHeaders.buildRequestHeadersForUrl(url) }
            val reqBuilder = Request.Builder()
                .url(url)
                .get()
                .addHeader("Range", "bytes=0-0")
            resolvedHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
            client.newCall(reqBuilder.build()).execute().use { response ->
                response.code in 400..499
            }
        }.getOrDefault(false)
    }

    fun invalidateVideo(videoId: String, badUrl: String? = null) {
        if (badUrl != null) {
            formatCache.entries.removeIf { it.value.videoId == videoId && it.value.audioUrl == badUrl }
        } else {
            formatCache.entries.removeIf { it.value.videoId == videoId }
        }
    }

    fun clearCache() {
        formatCache.clear()
    }

    suspend fun getStreamUrl(videoId: String, forceRefresh: Boolean = false): Result<String> {
        return getStreamDetails(videoId, forceRefresh).map { it.audioUrl }
    }

    suspend fun getStreamDetails(
        videoId: String,
        forceRefresh: Boolean = false,
        excludedUrls: Set<String> = emptySet()
    ): Result<StreamFormat> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val qualityPref = StreamQualityPrefs.quality.value
        val cacheKey = "${videoId}_${qualityPref.name}"

        // 1. Check bounded validated cache unless forceRefresh
        if (!forceRefresh) {
            val cached = formatCache[cacheKey]
            if (cached != null) {
                if (now < cached.expiredTimeMs && !YouTubeService.isStreamUrlExpired(cached.audioUrl) && cached.audioUrl !in excludedUrls) {
                    if (!is403Url(cached.audioUrl, cached.headers)) {
                        Log.d(TAG, "Cache HIT for $videoId (itag=${cached.itag} source=${cached.source})")
                        return@withContext Result.success(cached)
                    } else {
                        Log.w(TAG, "Cached URL for $videoId returned 4xx, invalidating format")
                        formatCache.remove(cacheKey)
                    }
                } else if (now >= cached.expiredTimeMs || YouTubeService.isStreamUrlExpired(cached.audioUrl)) {
                    Log.d(TAG, "Cached URL for $videoId expired, refreshing")
                    formatCache.remove(cacheKey)
                } else if (cached.audioUrl in excludedUrls) {
                    // Try alternative cached format immediately before full re-extraction
                    val alt = cached.alternativeCandidates.firstOrNull { cand ->
                        cand.url !in excludedUrls &&
                            !YouTubeService.isStreamUrlExpired(cand.url) &&
                            !is403Url(cand.url, cand.headers)
                    }
                    if (alt != null) {
                        val promoted = StreamFormat(
                            videoId = videoId,
                            itag = alt.itag,
                            audioUrl = alt.url,
                            expiredTimeMs = parseUrlExpiry(alt.url) ?: (now + DEFAULT_TTL_MS),
                            source = alt.source.ifBlank { cached.source },
                            codec = alt.codec,
                            mimeType = alt.mimeType,
                            headers = alt.headers,
                            alternativeCandidates = cached.alternativeCandidates.filter { it.url != alt.url }
                        )
                        putBoundedCache(cacheKey, promoted)
                        return@withContext Result.success(promoted)
                    }
                    formatCache.remove(cacheKey)
                }
            }
        } else {
            formatCache.remove(cacheKey)
        }

        // 2. Coalesce concurrent identical extraction requests for the same cacheKey
        if (!forceRefresh && excludedUrls.isEmpty()) {
            inFlightRequests[cacheKey]?.let { existing ->
                return@withContext existing.await()
            }
        }

        val deferred = CompletableDeferred<Result<StreamFormat>>()
        val isOwner = if (!forceRefresh && excludedUrls.isEmpty()) {
            inFlightRequests.putIfAbsent(cacheKey, deferred) == null
        } else true

        if (!isOwner) {
            return@withContext inFlightRequests[cacheKey]?.await() ?: deferred.await()
        }

        val result: Result<StreamFormat> = try {
            val outcome = extractor.resolveStreamsDetailed(videoId)
            val candidates = outcome.candidates
            if (candidates.isEmpty()) {
                val errCode = outcome.errorCode ?: StreamException.EXTRACTION_FAILURE
                val errMsg = outcome.errorMessage
                    ?: "Extractor returned no playable streams for $videoId (source=${outcome.source})"
                Log.w(TAG, errMsg)
                Result.failure(StreamException(errCode, errMsg, isRecoverable = outcome.isRecoverable))
            } else {
                val ordered = selectOrderedAudioCandidates(candidates, qualityPref.itagPriority, excludedUrls)
                val selected = ordered.firstOrNull()
                if (selected == null) {
                    val err = "No compatible playable audio format found for $videoId among itags=${candidates.map { it.itag }}"
                    Log.w(TAG, err)
                    Result.failure(StreamException(StreamException.UNSUPPORTED_FORMAT, err, isRecoverable = true))
                } else {
                    val expiryMs = parseUrlExpiry(selected.url) ?: (System.currentTimeMillis() + DEFAULT_TTL_MS)
                    val format = StreamFormat(
                        videoId = videoId,
                        itag = selected.itag,
                        audioUrl = selected.url,
                        expiredTimeMs = expiryMs,
                        source = outcome.source,
                        codec = selected.codec,
                        mimeType = selected.mimeType,
                        headers = selected.headers,
                        alternativeCandidates = ordered.drop(1)
                    )
                    putBoundedCache(cacheKey, format)
                    Log.i(TAG, "Resolved stream for $videoId (itag=${selected.itag} codec=${selected.codec} quality=${qualityPref.name} source=${outcome.source})")
                    Result.success(format)
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Stream resolution exception for $videoId: ${e.message}", e)
            Result.failure(e)
        } finally {
            if (!forceRefresh && excludedUrls.isEmpty()) {
                inFlightRequests.remove(cacheKey, deferred)
            }
        }
        deferred.complete(result)
        result
    }

    private fun putBoundedCache(cacheKey: String, format: StreamFormat) {
        if (format.audioUrl.isBlank() || YouTubeService.isStreamUrlExpired(format.audioUrl) || YouTubeService.isAudioPreviewUrl(format.audioUrl)) {
            return
        }
        val now = System.currentTimeMillis()
        formatCache.entries.removeIf { now >= it.value.expiredTimeMs }
        if (formatCache.size >= MAX_FORMAT_CACHE_ENTRIES) {
            val oldestKey = formatCache.entries.minByOrNull { it.value.cachedAtMs }?.key
            if (oldestKey != null) formatCache.remove(oldestKey)
        }
        formatCache[cacheKey] = format
    }

    private fun selectOrderedAudioCandidates(
        candidates: List<ResolvedStreamCandidate>,
        priorityList: List<Int> = ITAG.PREFERRED_AUDIO_ITAGS,
        excludedUrls: Set<String> = emptySet()
    ): List<ResolvedStreamCandidate> {
        val eligible = candidates.filter { cand ->
            cand.url.startsWith("http", ignoreCase = true) &&
                cand.url !in excludedUrls &&
                !YouTubeService.isAudioPreviewUrl(cand.url) &&
                !YouTubeService.isStreamUrlExpired(cand.url) &&
                !ITAG.isVideoOnlyItag(cand.itag) &&
                isSupportedCodecAndMime(cand)
        }
        if (eligible.isEmpty()) return emptyList()

        val ordered = mutableListOf<ResolvedStreamCandidate>()
        for (preferredItag in priorityList) {
            ordered.addAll(eligible.filter { it.itag == preferredItag && it !in ordered })
        }
        for (cand in eligible) {
            if (cand !in ordered && ITAG.isPlayableAudioItag(cand.itag)) {
                ordered.add(cand)
            }
        }
        for (cand in eligible) {
            if (cand !in ordered) {
                ordered.add(cand)
            }
        }
        return ordered
    }

    private fun isSupportedCodecAndMime(cand: ResolvedStreamCandidate): Boolean {
        val mime = cand.mimeType.lowercase()
        val codec = cand.codec.lowercase()
        if (mime.isNotBlank() && !mime.contains("audio", ignoreCase = true)) return false
        if (codec.contains("avc1") || codec.contains("vp9") || codec.contains("vp09") || codec.contains("av01")) {
            return false
        }
        if (codec.isNotBlank()) {
            return codec.contains("opus") || codec.contains("mp4a") || codec.contains("aac") ||
                codec.contains("vorbis") || codec.contains("mp3") || codec.contains("flac") ||
                ITAG.isPlayableAudioItag(cand.itag)
        }
        return ITAG.isPlayableAudioItag(cand.itag) || mime.contains("audio")
    }

    private fun parseUrlExpiry(url: String): Long? {
        return runCatching {
            val match = Regex("""[?&]expire=(\d+)""").find(url)
            match?.groupValues?.get(1)?.toLongOrNull()?.let { expSec ->
                (expSec * 1000L) - (180 * 1000L)
            }
        }.getOrNull()
    }
}
