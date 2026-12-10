package com.example

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.model.Playlist
import com.example.model.PlaylistSourceType
import com.example.model.Track
import com.example.ui.components.AddToPlaylistBottomSheet
import com.example.ui.screens.playlist.PlaylistDetailScreen
import com.example.ui.theme.FlinsMusicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistUiContextMenuTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val track1 = Track(
        id = "yt_VidOne00001",
        title = "Midnight Skyline",
        artist = "Kairo",
        artwork = "https://i.ytimg.com/vi/VidOne00001/hqdefault.jpg",
        durationSeconds = 205
    )

    @Test
    fun `test19_composeUi_ownedPlaylistMenuShowsOwnerActionsAndConfirmationDialog`() {
        val ownedPlaylist = Playlist(
            id = "PL_UI_OWNED",
            name = "My Mix 2026",
            description = "Curated",
            trackIds = listOf(track1.id),
            isUserCreated = true,
            sourceType = PlaylistSourceType.USER_OWNED,
            isSavedInLibrary = true,
            isEditable = true
        )
        var deletedId: String? = null
        composeRule.setContent {
            FlinsMusicTheme {
                PlaylistDetailScreen(
                    playlist = ownedPlaylist,
                    allTracks = listOf(track1),
                    likedTrackIds = emptySet(),
                    currentPlayingTrack = null,
                    onTrackClick = { _, _ -> },
                    onLikeToggle = {},
                    onTrackOptionsClick = {},
                    onDeletePlaylist = { deletedId = it },
                    onUpdatePlaylist = { _, _, _, _ -> },
                    onRemoveTrack = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("edit_playlist_button").assertIsDisplayed()
        composeRule.onNodeWithTag("playlist_more_menu_button").performClick()
        composeRule.onNodeWithText("Rename & Edit Details").assertIsDisplayed()
        composeRule.onNodeWithText("Add Songs").assertIsDisplayed()
        composeRule.onNodeWithText("Delete Playlist").performClick()
        composeRule.onNodeWithText("Delete Playlist?").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").performClick()
        assertEquals("PL_UI_OWNED", deletedId)
    }

    @Test
    fun `test20_composeUi_publicPlaylistHidesOwnerActionsAndAllowsAddToLibrary`() {
        val publicPlaylist = Playlist(
            id = "PL_UI_PUB",
            name = "Top Global 50",
            description = "Charts",
            trackIds = listOf(track1.id),
            isUserCreated = false,
            sourceType = PlaylistSourceType.PUBLIC_UNSAVED,
            isSavedInLibrary = false,
            isEditable = false
        )
        var addToLibraryClicked = false

        composeRule.setContent {
            FlinsMusicTheme {
                PlaylistDetailScreen(
                    playlist = publicPlaylist,
                    allTracks = listOf(track1),
                    likedTrackIds = emptySet(),
                    currentPlayingTrack = null,
                    onTrackClick = { _, _ -> },
                    onLikeToggle = {},
                    onTrackOptionsClick = {},
                    onDeletePlaylist = {},
                    onAddToLibrary = { addToLibraryClicked = true },
                    onRemoveFromLibrary = {},
                    onBack = {}
                )
            }
        }

        composeRule.onAllNodesWithText("Rename & Edit Details").assertCountEquals(0)
        composeRule.onNodeWithTag("header_library_action_button").assertIsDisplayed().performClick()
        assertTrue(addToLibraryClicked)

        // Check playlist more menu does not show Delete Playlist or Add Songs
        composeRule.onNodeWithTag("playlist_more_menu_button").performClick()
        composeRule.onAllNodesWithText("Add to Library").assertCountEquals(2)
        composeRule.onAllNodesWithText("Delete Playlist").assertCountEquals(0)
        composeRule.onAllNodesWithText("Add Songs").assertCountEquals(0)
    }

    @Test
    fun `test21_composeUi_addToPlaylistPickerExcludesReadOnlySavedPlaylists`() {
        val savedPublic = Playlist(
            id = "PL_SAVED_ONLY",
            name = "ReadOnly Saved",
            isUserCreated = false,
            sourceType = PlaylistSourceType.SAVED_PUBLIC,
            isSavedInLibrary = true,
            isEditable = false
        )
        val owned = Playlist(
            id = "PL_EDITABLE_ONLY",
            name = "Editable Personal",
            isUserCreated = true,
            sourceType = PlaylistSourceType.USER_OWNED,
            isSavedInLibrary = true,
            isEditable = true
        )

        composeRule.setContent {
            FlinsMusicTheme {
                AddToPlaylistBottomSheet(
                    track = track1,
                    playlists = listOf(savedPublic, owned),
                    onSelectPlaylist = {},
                    onCreateNewPlaylist = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithText("Editable Personal").assertIsDisplayed()
        composeRule.onAllNodesWithText("ReadOnly Saved").assertCountEquals(0)
    }
}
