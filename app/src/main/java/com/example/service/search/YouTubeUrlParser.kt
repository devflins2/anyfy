package com.example.service.search

import java.net.URLDecoder

sealed class ParsedYouTubeLink {
    data class Video(val rawId: String) : ParsedYouTubeLink() {
        val prefixedId: String get() = "yt_$rawId"
    }
    data class Playlist(val playlistId: String) : ParsedYouTubeLink()
    data class Album(val browseId: String) : ParsedYouTubeLink()
    data class Artist(val browseId: String) : ParsedYouTubeLink()
}

/**
 * Parses YouTube / YouTube Music URLs pasted into Anyfy's search bar
 * (music.youtube.com, youtube.com, youtu.be, shorts, live, playlists, albums, channels).
 */
object YouTubeUrlParser {
    private val URL_HINT = Regex("^(https?://)?((www|m|music)\\.)?(youtube\\.com|youtu\\.be)/.+", RegexOption.IGNORE_CASE)
    private val VIDEO_ID_REGEX = Regex("^[a-zA-Z0-9_-]{11}$")

    fun isYouTubeUrl(input: String): Boolean {
        val trimmed = input.trim()
        return URL_HINT.matches(trimmed) || trimmed.startsWith("anyfy://", ignoreCase = true)
    }

    fun parse(input: String): ParsedYouTubeLink? {
        val raw = input.trim()
        if (!isYouTubeUrl(raw)) return null

        val normalized = if (!raw.startsWith("http://", ignoreCase = true) && !raw.startsWith("https://", ignoreCase = true)) {
            "https://$raw"
        } else raw

        val queryParams = parseQueryParams(normalized)
        val path = extractPath(normalized)

        // Direct channel / artist URLs: /channel/UC..., /browse/UC...
        val channelMatch = Regex("/(channel|browse)/(UC[a-zA-Z0-9_-]{10,})").find(path)
        if (channelMatch != null) {
            return ParsedYouTubeLink.Artist(channelMatch.groupValues[2])
        }

        // Direct album browse URLs: /browse/MPRE...
        val albumBrowseMatch = Regex("/browse/(MPREb_[a-zA-Z0-9_-]+)").find(path)
        if (albumBrowseMatch != null) {
            return ParsedYouTubeLink.Album(albumBrowseMatch.groupValues[1])
        }

        // Direct browse playlist URLs: /browse/VLPL... or /browse/PL...
        val plBrowseMatch = Regex("/browse/(?:VL)?(PL[a-zA-Z0-9_-]+|RD[a-zA-Z0-9_-]+|OLAK5uy_[a-zA-Z0-9_-]+|LM)").find(path)
        if (plBrowseMatch != null) {
            val id = plBrowseMatch.groupValues[1]
            return if (id.startsWith("OLAK5uy_")) ParsedYouTubeLink.Album(id) else ParsedYouTubeLink.Playlist(id)
        }

        // Short youtu.be/<id> links (prefer video if ?v= or path exists, else playlist)
        if (normalized.contains("youtu.be/", ignoreCase = true)) {
            val seg = path.trim('/').substringBefore('/').substringBefore('?')
            if (VIDEO_ID_REGEX.matches(seg)) {
                return ParsedYouTubeLink.Video(seg)
            }
        }

        // /shorts/<id> or /live/<id> or /embed/<id>
        val specialVideoMatch = Regex("/(?:shorts|live|embed|v)/([a-zA-Z0-9_-]{11})").find(path)
        if (specialVideoMatch != null) {
            return ParsedYouTubeLink.Video(specialVideoMatch.groupValues[1])
        }

        // Query param ?v=<11-char-id>
        val vParam = queryParams["v"]?.trim().orEmpty()
        if (VIDEO_ID_REGEX.matches(vParam)) {
            return ParsedYouTubeLink.Video(vParam)
        }

        // Query param ?list=...
        val listParam = queryParams["list"]?.trim().orEmpty()
        if (listParam.isNotBlank()) {
            return if (listParam.startsWith("OLAK5uy_")) {
                ParsedYouTubeLink.Album(listParam)
            } else {
                ParsedYouTubeLink.Playlist(listParam.removePrefix("VL"))
            }
        }

        return null
    }

    private fun extractPath(url: String): String {
        val afterProto = url.substringAfter("://", url)
        val slashIdx = afterProto.indexOf('/')
        if (slashIdx < 0) return "/"
        return afterProto.substring(slashIdx).substringBefore('?').substringBefore('#')
    }

    private fun parseQueryParams(url: String): Map<String, String> {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return emptyMap()
        val query = url.substring(qIdx + 1).substringBefore('#')
        val map = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val eqIdx = pair.indexOf('=')
            if (eqIdx > 0) {
                val k = pair.substring(0, eqIdx)
                val v = runCatching { URLDecoder.decode(pair.substring(eqIdx + 1), "UTF-8") }.getOrDefault(pair.substring(eqIdx + 1))
                map[k] = v
            }
        }
        return map
    }
}
