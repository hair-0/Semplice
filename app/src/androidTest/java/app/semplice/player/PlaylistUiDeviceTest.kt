package app.semplice.player

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.library.LibraryCategory
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaylistUiDeviceTest : PlayerSmokeFixture() {
    @Test fun playlistTabStarPickerAndBulkSelectionSurviveRecreation() {
        val track = trackId(fixture("qa.wav", "audio/wav"))
        val name = "QA " + UUID.randomUUID().toString().take(8)
        val prefs = runBlocking { graph.settings.settings.first() }
        val id = runBlocking { graph.library.createPlaylist(name) }
        try {
            runBlocking {
                graph.settings.setLibraryOrder(LibraryCategory.entries, default = LibraryCategory.ALBUMS)
            }
            compose.onNodeWithTag("tab-Library").performClick()
            waitForTag("library-PLAYLISTS")
            compose.onNodeWithTag("library-PLAYLISTS").assertIsDisplayed().performClick()
            waitForTag("star-playlist-$id")
            compose.onAllNodesWithTag("bubble-tab-frame").assertCountEquals(1)
            val inFrame = hasAnyAncestor(hasTestTag("bubble-tab-frame"))
            compose.onNodeWithTag("library-PLAYLISTS").assert(inFrame)
            compose.onNodeWithTag("playlist-local-tab").assert(!inFrame)
            compose.onNodeWithTag("playlist-starred-tab").assert(!inFrame)
            compose.onNodeWithTag("playlist-underline").assertIsDisplayed()
            compose.onNodeWithTag("new-playlist").assert(!inFrame)
            compose.onNodeWithTag("playlist-section-menu").assert(!inFrame)
            compose.onNodeWithTag("star-playlist-$id").performClick()
            compose.waitUntil(30_000) { runBlocking { graph.db.aiRecords().playlistStarred(id) } }
            compose.onNodeWithTag("playlist-starred-tab").performClick()
            compose.onNodeWithTag("playlist-starred-tab").assertIsSelected()
            compose.onNodeWithText(name).performClick()
            waitForTag("playlist-add-songs")
            compose.onNodeWithTag("playlist-add-songs").performClick()
            waitForTag("playlist-pick:$track")
            compose.onNodeWithTag("playlist-pick:$track").performClick()
            compose.onNodeWithTag("playlist-picker-done").performClick()
            waitForTag("track:$track")
            compose.activityRule.scenario.recreate()
            waitForTag("playlist-multiselect")
            compose.onNodeWithTag("playlist-multiselect").performScrollTo().performClick()
            waitForTag("playlist-select-all")
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("playlist-select-all") and isEnabled() and
                    SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState,
                        androidx.compose.ui.state.ToggleableState.On)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("playlist-select-all").performClick().assertIsOff()
            compose.onNodeWithTag("playlist-batch-remove").assertIsNotEnabled()
            assertEquals(listOf(track), runBlocking { graph.db.aiRecords().playlistSongs(id) })
        } finally {
            runBlocking {
                graph.library.deletePlaylist(id)
                graph.settings.setLibraryOrder(prefs.libraryOrder, prefs.hiddenLibraryCategories, prefs.defaultLibrary)
            }
        }
    }
}
