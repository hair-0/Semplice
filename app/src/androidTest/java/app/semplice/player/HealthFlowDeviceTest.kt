package app.semplice.player

import android.os.Build
import androidx.compose.ui.test.*
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in test on a fresh disposable emulator with no user tracks or previous scan. */
class HealthFlowDeviceTest : PlayerSmokeFixture() {
    @Test fun duplicateComparisonIsReadOnlyAndSelectionsStayInOneCategory() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("healthDemo") == "true")
        require("Emulator" in Build.MODEL || "sdk" in Build.PRODUCT)
        val id = "library-health"
        val ready = "plugin-ready-$id"
        val store = graph.scripts.store
        runBlocking {
            store.awaitReady()
            require(graph.db.library().indexRows().isEmpty() && graph.db.features().scan() == null)
            require(store.installed.value.single { it.manifest.id == id }.pendingReview)
        }
        val zh = compose.activity.resources.configuration.locales[0].language == "zh"
        fun find(cn: String, en: String) = hasText(if (zh) cn else en)
        fun clickRow(cn: String, en: String) {
            waitForTag(ready)
            val item = find(cn, en)
            compose.onNodeWithTag(ready).performScrollToNode(item)
            compose.onNode(item).performClick()
        }
        fun back() = compose.onNodeWithContentDescription(compose.activity.getString(R.string.back)).performClick()
        try {
            compose.onNodeWithTag("tab-Search").performClick()
            waitForTag("discover-list")
            compose.onNodeWithTag("discover-list").performScrollToNode(hasTestTag("discover-$id"))
            compose.onNodeWithTag("discover-$id").performClick()
            waitForTag("plugin-review-$id")
            for (permission in listOf("library", "lyrics")) {
                compose.onNodeWithTag("plugin-grant-$permission").performScrollTo().assertIsOn()
            }
            compose.onNodeWithTag("plugin-confirm").performClick()
            waitForTag("health-folders")
            compose.onNodeWithTag("health-folders").performClick()
            waitForTag("folder-management")
            compose.onNodeWithTag("add-music-folder").assertIsDisplayed()
            val songs = List(2) { fixture("qa.wav", "audio/wav") }
            val source = instrumentation.context.assets.open("audio/qa.wav").use { it.readBytes() }
            back()
            clickRow("开始检查", "Start scan")
            compose.onNodeWithTag("health-folders").assertDoesNotExist()
            val scan = runBlocking { withTimeout(90_000) {
                graph.health.state.first { it?.status == "done" }
            } }
            assertEquals(2, scan?.done)
            compose.waitUntil(60_000) {
                compose.onAllNodes(find("增量检查", "Check changes")).fetchSemanticsNodes().isNotEmpty()
            }
            clickRow("文件完全相同", "Identical files")
            waitForTag("health-compare-0")
            compose.onNodeWithTag("health-compare-0").performClick()
            waitForTag("health-compare")
            compose.waitUntil(45_000) {
                compose.onAllNodes(find("对照文件 1", "Match 1")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(find("所选文件", "Selected file")).assertIsDisplayed()
            compose.onNodeWithText(compose.activity.getString(R.string.done)).performClick()
            back()
            clickRow("缺少歌词", "Missing lyrics")
            waitForTag("plugin-select-page")
            compose.onNodeWithTag("plugin-select-page").assertIsOn()
            waitForTag("plugin-clear-selection")
            compose.onNodeWithTag("plugin-clear-selection").assertTextContains("2", substring = true)
            compose.onNodeWithTag("plugin-select-page").performClick()
            compose.onNodeWithTag("plugin-clear-selection").assertDoesNotExist()
            back()
            clickRow("缺少封面", "Missing artwork")
            waitForTag("plugin-select-page")
            compose.onNodeWithTag("plugin-select-page").assertIsOn()
            compose.onNodeWithTag("plugin-clear-selection").assertTextContains("2", substring = true)
            for (uri in songs) assertArrayEquals(source, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
        } finally {
            runBlocking {
                graph.health.clear()
                store.permissions(id, emptySet())
            }
        }
    }
}
