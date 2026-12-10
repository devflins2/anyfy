package com.example.service.integrations

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class RoomInvitePreview(
    val code: String,
    val name: String,
    val hostName: String = "",
    val participantCount: Int = 0,
    val maxParticipants: Int = 20,
    val isLocked: Boolean = false,
    val isPlaying: Boolean = false,
    val currentTrackTitle: String? = null,
    val currentTrackArtist: String? = null,
    val isVerifiedRemote: Boolean = false
)

enum class RoomValidationFailureReason {
    AUTH_REQUIRED,
    INVALID_CODE,
    ROOM_EXPIRED,
    ROOM_NOT_FOUND,
    ROOM_FULL,
    ROOM_LOCKED,
    NETWORK_ERROR
}

class RoomValidationException(
    val reason: RoomValidationFailureReason,
    message: String
) : IllegalStateException(message)

data class LegacyInviteNotice(
    val hintCode: String? = null
)

/**
 * Backend-backed Room Code validation & normalization utilities for Together Listening.
 * Together Listening uses Room Codes only (e.g. FM-2269); invitation URL generation has been removed.
 */
object TogetherInviteLinks {
    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun normalizeRoomCode(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var cleaned = raw.trim().uppercase().replace("\\s+".toRegex(), "")
        if (cleaned.startsWith("FM") && !cleaned.startsWith("FM-") && cleaned.drop(2).matches(Regex("^\\d{4,6}$"))) {
            cleaned = "FM-${cleaned.drop(2)}"
        } else if (cleaned.matches(Regex("^\\d{4,6}$"))) {
            cleaned = "FM-$cleaned"
        }
        return if (cleaned.matches(Regex("^[A-Z0-9_-]{3,24}$"))) cleaned else ""
    }

    /**
     * Safely detects legacy Together invitation URLs so they never create sessions or auto-join,
     * allowing the UI to display a clear notice that Together now uses Room Codes only.
     */
    fun parseLegacyInviteNotice(uriString: String?): LegacyInviteNotice? {
        if (uriString.isNullOrBlank()) return null
        val uri = runCatching { Uri.parse(uriString.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty()

        val isCustomTogether = (scheme == "anyfy" || scheme == "flinsmusic") && host == "together"
        val isHttpTogether = (scheme == "https" || scheme == "http") &&
            (path.startsWith("/join", ignoreCase = true) || path.startsWith("/together", ignoreCase = true))

        if (!isCustomTogether && !isHttpTogether) return null

        val queryCode = uri.getQueryParameter("code")
        val pathCode = if (queryCode.isNullOrBlank()) {
            uri.pathSegments.lastOrNull()?.takeUnless {
                it.equals("join", ignoreCase = true) || it.equals("together", ignoreCase = true)
            }
        } else null
        val hint = normalizeRoomCode(queryCode ?: pathCode).takeIf { it.isNotBlank() }
        return LegacyInviteNotice(hintCode = hint)
    }

    suspend fun fetchRoomPreview(
        code: String,
        candidateBaseUrls: List<String>,
        client: OkHttpClient = defaultHttpClient
    ): Result<RoomInvitePreview> = withContext(Dispatchers.IO) {
        val normalized = normalizeRoomCode(code)
        if (normalized.isBlank()) {
            return@withContext Result.failure(
                RoomValidationException(
                    RoomValidationFailureReason.INVALID_CODE,
                    "Invalid room code format. Enter a code like FM-2269."
                )
            )
        }

        val orderedBases = candidateBaseUrls
            .map { it.trim().trimEnd('/') }
            .filter { it.startsWith("https://") || it.startsWith("http://") }
            .distinct()

        if (orderedBases.isEmpty()) {
            return@withContext Result.failure(
                RoomValidationException(
                    RoomValidationFailureReason.NETWORK_ERROR,
                    "Network failure: no Together backend endpoint configured."
                )
            )
        }

        var serverError: RoomValidationException? = null
        var sawNetworkError = false

        for (base in orderedBases) {
            val request = Request.Builder()
                .url("$base/api/rooms/${Uri.encode(normalized)}")
                .get()
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    val json = runCatching { JSONObject(bodyStr) }.getOrNull()
                    if (response.isSuccessful && json?.optBoolean("success", false) == true) {
                        val r = json.optJSONObject("room") ?: return@use
                        val trk = r.optJSONObject("currentTrack")
                        val count = r.optInt("participantCount", 0)
                        val maxCount = r.optInt("maxParticipants", 20)
                        val locked = r.optBoolean("isLocked", false)
                        return@withContext Result.success(
                            RoomInvitePreview(
                                code = normalizeRoomCode(r.optString("code", normalized)).ifBlank { normalized },
                                name = r.optString("name", "Anyfy Listening Party"),
                                hostName = r.optString("hostName", ""),
                                participantCount = count,
                                maxParticipants = maxCount,
                                isLocked = locked,
                                isPlaying = r.optBoolean("isPlaying", false),
                                currentTrackTitle = trk?.optString("title")?.takeIf { it.isNotBlank() },
                                currentTrackArtist = trk?.optString("artist")?.takeIf { it.isNotBlank() },
                                isVerifiedRemote = true
                            )
                        )
                    } else if (json != null && json.has("success")) {
                        val errCode = json.optString("errorCode", "")
                        val msg = json.optString("error").ifBlank { "Room not found or has ended." }
                        val reason = when {
                            response.code == 410 || errCode == "ROOM_EXPIRED" -> RoomValidationFailureReason.ROOM_EXPIRED
                            response.code == 400 || errCode == "INVALID_CODE" -> RoomValidationFailureReason.INVALID_CODE
                            else -> RoomValidationFailureReason.ROOM_NOT_FOUND
                        }
                        serverError = RoomValidationException(reason, msg)
                        return@withContext Result.failure(serverError)
                    } else if (response.code == 404 || response.code == 410 || response.code == 400) {
                        val reason = when (response.code) {
                            410 -> RoomValidationFailureReason.ROOM_EXPIRED
                            400 -> RoomValidationFailureReason.INVALID_CODE
                            else -> RoomValidationFailureReason.ROOM_NOT_FOUND
                        }
                        serverError = RoomValidationException(reason, "Room not found or has ended.")
                    } else {
                        sawNetworkError = true
                    }
                }
            } catch (_: IOException) {
                sawNetworkError = true
            } catch (_: Exception) {
                sawNetworkError = true
            }
        }

        val capturedError = serverError
        if (capturedError != null) {
            return@withContext Result.failure(capturedError)
        }

        Result.failure(
            RoomValidationException(
                RoomValidationFailureReason.NETWORK_ERROR,
                if (sawNetworkError) {
                    "Network failure: could not reach Together server to validate $normalized."
                } else {
                    "Unable to validate room code $normalized right now."
                }
            )
        )
    }
}
