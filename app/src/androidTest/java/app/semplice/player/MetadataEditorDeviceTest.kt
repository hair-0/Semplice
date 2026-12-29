package app.semplice.player

import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.library.readEmbedded
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MetadataEditorDeviceTest : PlayerSmokeFixture() {
    @Test fun localSaveThenConfirmNameAndReadBackTheFile() {
        val uri = fixture("qa.mp3", "audio/mpeg")
        val id = trackId(uri)
        val before = context.contentResolver.readEmbedded(uri)
        val title = "Semplice QA " + UUID.randomUUID().toString().take(8)
        val player = connect()
        runBlocking { graph.library.refreshNow() }
        waitForTag("track:$id")
        compose.onNodeWithTag("track:$id").performClick()
        // A short fixture can finish before the software renderer draws its first frame.
        // Editing only requires that this exact queue entry is selected.
        awaitPlayer(60_000) { player.currentMediaItem?.mediaId == id && player.playerError == null }
        onPlayerLooper { player.pause() }
        compose.onNodeWithTag("open-full-player").performClick()
        waitForTag("player-controls")
        compose.onNodeWithTag("player-more").performClick()
        compose.onNodeWithTag("show-metadata").performClick()
        waitForTag("metadata-track-title")
        compose.onNodeWithTag("metadata-track-title").performTextReplacement(title)
        fun scroll(tag: String): SemanticsNodeInteraction {
            compose.onNodeWithTag("metadata-details").performScrollToNode(hasTestTag(tag))
            return compose.onNodeWithTag(tag).performScrollTo()
        }
        scroll("metadata-save-local").performClick()
        compose.waitUntil(30_000) { runBlocking { graph.library.track(id)?.title } == title }
        assertEquals(before, context.contentResolver.readEmbedded(uri))
        scroll("metadata-rename").assertIsOff().performClick()
        scroll("metadata-name-preview").assertTextContains("$title.mp3", substring = true)
        scroll("metadata-save-file").performClick()
        waitForTag("metadata-confirm")
        assertEquals(before, context.contentResolver.readEmbedded(uri))
        compose.onNodeWithTag("metadata-confirm").performClick()
        compose.waitUntil(60_000) {
            runBlocking { graph.fileTags.info(checkNotNull(graph.library.track(id))).name } == "$title.mp3"
        }
        assertEquals(title, context.contentResolver.readEmbedded(uri).tags.title)
    }
}
