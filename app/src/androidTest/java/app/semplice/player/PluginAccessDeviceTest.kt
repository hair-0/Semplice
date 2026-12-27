package app.semplice.player

import android.os.Build
import androidx.compose.ui.test.*
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Use a fresh emulator. The test grants local access only and never invokes a model. */
class PluginAccessDeviceTest : PlayerSmokeFixture() {
    @Test fun switchingToALyricTaskRetainsTheChosenSongThroughAccessReview() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("grantDemo") == "true")
        require("Emulator" in Build.MODEL || "sdk" in Build.PRODUCT)
        val id = "ai-library"
        val store = graph.scripts.store
        runBlocking {
            store.awaitReady()
            require(store.installed.value.single { it.manifest.id == id }.pendingReview)
            require(graph.db.library().indexRows().isEmpty())
        }
        val initial = setOf("storage", "library")
        val uri = fixture("qa.wav", "audio/wav")
        val title = runBlocking {
            requireNotNull(graph.library.track(trackId(uri))).title
        }
        val ready = "plugin-ready-$id"
        val zh = compose.activity.resources.configuration.locales[0].language == "zh"
        val list = compose.onNodeWithTag(ready)
        val track = hasText(title) and hasAnyAncestor(hasTestTag(ready))
        try {
            runBlocking {
                store.permissions(id, initial)
                store.writeValue(id, "mode", "\"language\"")
            }
            compose.onNodeWithTag("tab-Search").performClick()
            waitForTag("discover-list")
            compose.onNodeWithTag("discover-list").performScrollToNode(hasTestTag("discover-$id"))
            compose.onNodeWithTag("discover-$id").performClick()
            waitForTag(ready)
            compose.onNodeWithText(if (zh) "选择歌曲" else "Choose a track").performClick()
            waitForTag("plugin-search")
            compose.onNode(track).performClick()
            waitForTag("plugin-review-access")
            compose.onNode(track).assertIsDisplayed()
            assertEquals(initial, store.granted(id))
            compose.onNodeWithTag("plugin-review-access").performClick()
            waitForTag("plugin-grant-lyrics")
            compose.onNodeWithTag("plugin-grant-lyrics").performScrollTo().assertIsOff().performClick()
            compose.onNodeWithTag("plugin-confirm").performClick()
            compose.waitUntil(60_000) {
                store.granted(id) == initial + "lyrics" &&
                    compose.onAllNodesWithTag("plugin-review-access").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodes(track).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(track).assertIsDisplayed()
            val button = hasText(if (zh) "同意并继续" else "Accept & continue")
            list.performScrollToNode(button)
            compose.onNode(button).assertIsDisplayed()
        } finally {
            runBlocking {
                if ("storage" in store.granted(id)) store.writeValue(id, "mode", null)
                store.permissions(id, emptySet())
            }
        }
    }
}
