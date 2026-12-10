package com.example

import com.example.model.SearchCategory
import com.example.service.integrations.ytmusic.YtMusicParser
import com.example.service.search.ParsedYouTubeLink
import com.example.service.search.YouTubeUrlParser
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4SearchAndBrowseTest {

    @Test
    fun `search category enum includes Videos and parses label`() {
        assertEquals(SearchCategory.VIDEOS, SearchCategory.fromLabel("Videos"))
        assertEquals(SearchCategory.VIDEOS, SearchCategory.fromLabel("videos"))
    }

    @Test
    fun `youtube url parser resolves watch short shorts playlist album and channel links`() {
        val watch = YouTubeUrlParser.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc")
        assertTrue(watch is ParsedYouTubeLink.Video)
        assertEquals("dQw4w9WgXcQ", (watch as ParsedYouTubeLink.Video).rawId)
        assertEquals("yt_dQw4w9WgXcQ", watch.prefixedId)

        val shortLink = YouTubeUrlParser.parse("https://youtu.be/9bZkp7q19f0?t=42")
        assertTrue(shortLink is ParsedYouTubeLink.Video)
        assertEquals("9bZkp7q19f0", (shortLink as ParsedYouTubeLink.Video).rawId)

        val shorts = YouTubeUrlParser.parse("https://www.youtube.com/shorts/kJQP7kiw5Fk")
        assertTrue(shorts is ParsedYouTubeLink.Video)
        assertEquals("kJQP7kiw5Fk", (shorts as ParsedYouTubeLink.Video).rawId)

        val playlist = YouTubeUrlParser.parse("https://music.youtube.com/playlist?list=PL1234567890abcdef")
        assertTrue(playlist is ParsedYouTubeLink.Playlist)
        assertEquals("PL1234567890abcdef", (playlist as ParsedYouTubeLink.Playlist).playlistId)

        val albumList = YouTubeUrlParser.parse("https://music.youtube.com/playlist?list=OLAK5uy_k999testalbum")
        assertTrue(albumList is ParsedYouTubeLink.Album)
        assertEquals("OLAK5uy_k999testalbum", (albumList as ParsedYouTubeLink.Album).browseId)

        val albumBrowse = YouTubeUrlParser.parse("https://music.youtube.com/browse/MPREb_abcdefgh")
        assertTrue(albumBrowse is ParsedYouTubeLink.Album)
        assertEquals("MPREb_abcdefgh", (albumBrowse as ParsedYouTubeLink.Album).browseId)

        val artistChannel = YouTubeUrlParser.parse("https://music.youtube.com/channel/UC123456789012")
        assertTrue(artistChannel is ParsedYouTubeLink.Artist)
        assertEquals("UC123456789012", (artistChannel as ParsedYouTubeLink.Artist).browseId)

        assertFalse(YouTubeUrlParser.isYouTubeUrl("arijit singh"))
        assertNull(YouTubeUrlParser.parse("arijit singh kesariya"))
    }

    @Test
    fun `moods and genres parser extracts grid categories cleanly`() {
        val sampleJson = JSONObject().put(
            "contents",
            JSONObject().put(
                "singleColumnBrowseResultsRenderer",
                JSONObject().put(
                    "tabs",
                    JSONArray().put(
                        JSONObject().put(
                            "tabRenderer",
                            JSONObject().put(
                                "content",
                                JSONObject().put(
                                    "sectionListRenderer",
                                    JSONObject().put(
                                        "contents",
                                        JSONArray().put(
                                            JSONObject().put(
                                                "gridRenderer",
                                                JSONObject()
                                                    .put(
                                                        "header",
                                                        JSONObject().put(
                                                            "gridHeaderRenderer",
                                                            JSONObject().put(
                                                                "title",
                                                                JSONObject().put(
                                                                    "runs",
                                                                    JSONArray().put(JSONObject().put("text", "Moods & moments"))
                                                                )
                                                            )
                                                        )
                                                    )
                                                    .put(
                                                        "items",
                                                        JSONArray().put(
                                                            JSONObject().put(
                                                                "musicNavigationButtonRenderer",
                                                                JSONObject()
                                                                    .put(
                                                                        "buttonText",
                                                                        JSONObject().put(
                                                                            "runs",
                                                                            JSONArray().put(JSONObject().put("text", "Chill"))
                                                                        )
                                                                    )
                                                                    .put(
                                                                        "clickCommand",
                                                                        JSONObject().put(
                                                                            "browseEndpoint",
                                                                            JSONObject()
                                                                                .put("browseId", "FEmusic_moods_and_genres_category")
                                                                                .put("params", "ggMPOg1uX1JOQWZFeDByc2Y4")
                                                                        )
                                                                    )
                                                            )
                                                        )
                                                    )
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            )
        )

        val sections = YtMusicParser.parseMoodsAndGenresResponse(sampleJson)
        assertEquals(1, sections.size)
        assertEquals("Moods & moments", sections[0].title)
        assertEquals(1, sections[0].categories.size)
        assertEquals("Chill", sections[0].categories[0].title)
        assertEquals("FEmusic_moods_and_genres_category", sections[0].categories[0].browseId)
        assertEquals("ggMPOg1uX1JOQWZFeDByc2Y4", sections[0].categories[0].params)
    }

    @Test
    fun `next track metadata parser extracts fallback video details`() {
        val nextJson = JSONObject().put(
            "videoDetails",
            JSONObject()
                .put("videoId", "dQw4w9WgXcQ")
                .put("title", "Never Gonna Give You Up")
                .put("author", "Rick Astley")
                .put("channelId", "UCuAXFkgsw1L7xaCfnd5JJOw")
                .put("lengthSeconds", "213")
        )
        val track = YtMusicParser.parseNextTrackMetadata(nextJson, "dQw4w9WgXcQ")
        assertNotNull(track)
        assertEquals("yt_dQw4w9WgXcQ", track!!.id)
        assertEquals("Never Gonna Give You Up", track.title)
        assertEquals("Rick Astley", track.artist)
        assertEquals(213, track.durationSeconds)
    }
}
