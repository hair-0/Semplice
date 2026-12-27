package app.semplice.player

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.AppSettings
import app.semplice.player.data.LocalLog
import app.semplice.player.design.LogScene
import app.semplice.player.design.SempliceTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LocalLogDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun filteringAndCancelKeepAllModulesUntilAConfirmedClear() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "test-diagnostics-" + UUID.randomUUID())
        val log = LocalLog(root)
        var failures = 0
        try {
            runBlocking {
                log.event("cover", "rescan")
                log.event("updates", "available")
            }
            ui.setContent {
                SempliceTheme(AppSettings(fontPercent = 130), false) {
                    LogScene(log, 84.dp) { failures++ }
                }
            }
            ui.waitUntil(60_000) { ui.onAllNodesWithText("updates").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("diagnostic-export").assertTextContains("(2)", substring = true)
            ui.onNodeWithText("updates").performClick()
            ui.onNodeWithText("updates · available").assertIsDisplayed()
            ui.onNodeWithText("cover · rescan").assertDoesNotExist()
            ui.onNodeWithTag("diagnostic-export").assertTextContains("(1)", substring = true)
            ui.onNodeWithTag("diagnostic-clear").performClick()
            ui.onNodeWithText(context.getString(R.string.cancel)).performClick()
            assertEquals(2, runBlocking { log.read().entries.size })
            ui.onNodeWithTag("diagnostic-clear").performClick()
            ui.onNode(hasText(context.getString(R.string.clear_log)) and hasClickAction() and hasAnyAncestor(isDialog()))
                .performClick()
            ui.waitUntil(30_000) { ui.onAllNodesWithTag("diagnostic-empty").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("diagnostic-export").assertIsNotEnabled()
            assertTrue(runBlocking { log.read().entries.isEmpty() })
            assertEquals(0, failures)
        } finally { root.deleteRecursively() }
    }
}
