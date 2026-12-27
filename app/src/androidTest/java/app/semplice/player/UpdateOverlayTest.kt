package app.semplice.player

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.AppSettings
import app.semplice.player.design.DownloadProgress
import app.semplice.player.design.SempliceTheme
import app.semplice.player.design.UpdateOverlay
import app.semplice.player.design.UpdateScene
import app.semplice.player.updates.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class UpdateOverlayTest {
    @get:Rule val ui = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val offer = UpdateOffer(StableVersion(7, 1, 3), "https://example.org/test.apk".toHttpUrl(),
        2048L, "00".repeat(32), "Local release notes")
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    private fun awaitTag(tag: String) {
        ui.waitUntil(30_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun estimatesAreOnlyShownForLiveTransfers() {
        val current = mutableStateOf(UpdateState.Downloading(offer, 1_024L))
        val paused = mutableStateOf(false)
        ui.setContent {
            SempliceTheme(AppSettings(fontPercent = 130), false) {
                Column(Modifier.widthIn(max = 245.dp)) { DownloadProgress(current.value, paused = paused.value) }
            }
        }
        val estimate = ui.onNodeWithTag("update-transfer-estimate")
        estimate.assertDoesNotExist()
        ui.runOnIdle {
            current.value = current.value.copy(estimate = TransferEstimate(1_024L, 1L, android.os.SystemClock.elapsedRealtime()))
        }
        estimate.assertIsDisplayed().assert(hasText("/s", substring = true))
        ui.runOnIdle { paused.value = true }
        estimate.assertDoesNotExist()
        ui.runOnIdle {
            paused.value = false
            current.value = current.value.copy(estimate = TransferEstimate(1_024L, 1L, android.os.SystemClock.elapsedRealtime() - 6_000L))
        }
        estimate.assertDoesNotExist()
        ui.onNodeWithText("50%", substring = true).assertIsDisplayed()
    }

    @Test fun foregroundPromptDetailsProgressMinimizeAndCancel() {
        val id = "overlay-" + UUID.randomUUID()
        val folder = File(context.cacheDir, id)
        val reminder = context.getSharedPreferences(id, Context.MODE_PRIVATE)
        val blocked = mutableStateOf(true)
        val details = mutableStateOf(false)
        var opened: String? = null
        val links = object : UriHandler {
            override fun openUri(uri: String) { opened = uri }
        }
        var checks = 0
        var downloads = 0
        val resumed = CompletableDeferred<Long>()
        val source = object : UpdateSource {
            override suspend fun check(installed: InstalledVersion): ReleaseCheck {
                checks++
                return ReleaseCheck.Available(offer)
            }
            override suspend fun download(offer: UpdateOffer, destination: File, progress: (Long) -> Unit) {
                if (++downloads == 2) throw UpdateFailure(UpdateIssue.NETWORK)
                val bytes = offer.size / 2
                withContext(Dispatchers.IO) {
                    if (downloads == 4) resumed.complete(destination.length())
                    else destination.writeBytes(ByteArray(bytes.toInt()))
                }
                progress(bytes)
                awaitCancellation()
            }
        }
        try {
            val updates = AppUpdateCoordinator(context, scope, source, folder, reminder)
            ui.setContent {
                SempliceTheme(AppSettings(fontPercent = 130), false) {
                    Box(Modifier.widthIn(max = 275.dp).fillMaxSize()) {
                        CompositionLocalProvider(LocalUriHandler provides links) {
                            if (details.value) UpdateScene(updates, 0.dp)
                            UpdateOverlay(updates, 0.dp, details.value, blocked.value) { details.value = true }
                        }
                    }
                }
            }
            scope.launch { updates.checkOnStart() }
            ui.waitUntil(30_000) { updates.prompt.value == offer }
            ui.onNodeWithTag("startup-update").assertDoesNotExist()
            ui.runOnIdle { blocked.value = false }
            awaitTag("update-details")
            ui.onNodeWithText(offer.notes).assertIsDisplayed()
            ui.onNodeWithTag("update-details").performClick()
            awaitTag("update-download")
            ui.runOnIdle { assertTrue(details.value); assertNull(updates.prompt.value) }
            runBlocking { withContext(Dispatchers.Main) { updates.checkOnStart() } }
            ui.runOnIdle { assertEquals(1, checks); details.value = false }
            scope.launch { updates.checkOnStart(force = true) }
            awaitTag("update-now")
            ui.onNodeWithTag("update-now").performClick()
            awaitTag("update-window-progress")
            ui.waitUntil(30_000) { (updates.state.value as? UpdateState.Downloading)?.received == offer.size / 2 }
            ui.onNodeWithText("50%", substring = true).assertIsDisplayed()
            ui.onNodeWithTag("update-minimize").performClick()
            ui.onNodeWithTag("update-expand").performClick()
            ui.onNodeWithTag("update-window-details").performClick()
            awaitTag("update-progress")
            ui.onNodeWithTag("settings-UPDATE").performScrollToNode(hasText(offer.notes))
            ui.onNodeWithText(offer.notes).assertIsDisplayed()
            ui.onNodeWithTag("settings-UPDATE").performScrollToNode(hasTestTag("update-releases-page"))
            ui.onNodeWithTag("update-releases-page").performClick()
            ui.runOnIdle {
                assertEquals("https://github.com/hair-0/Semplice/releases", opened)
                details.value = false
            }
            awaitTag("update-window-cancel")
            ui.onNodeWithTag("update-window-cancel").performClick()
            ui.waitUntil(30_000) { (updates.state.value as? UpdateState.Available)?.issue == UpdateIssue.DOWNLOAD_CANCELED }
            ui.onNodeWithTag("update-window").assertDoesNotExist()
            assertTrue(folder.listFiles().orEmpty().isEmpty())
            ui.runOnIdle { updates.download() }
            awaitTag("update-window-retry")
            ui.onNodeWithTag("update-window-retry").performClick()
            awaitTag("update-window-cancel")
            ui.waitUntil(30_000) { (updates.state.value as? UpdateState.Downloading)?.received == offer.size / 2 }
            ui.runOnIdle { assertEquals(3, downloads) }
            ui.onNodeWithTag("update-window-pause").assertIsDisplayed().assertIsEnabled().performClick()
            ui.waitUntil(30_000) { (updates.state.value as? UpdateState.Available)?.partial == offer.size / 2 }
            awaitTag("update-window-retry")
            ui.onNodeWithTag("update-window-retry").assertIsDisplayed().performClick()
            awaitTag("update-window-cancel")
            ui.waitUntil(30_000) { resumed.isCompleted }
            assertEquals(offer.size / 2, runBlocking { resumed.await() })
            ui.onNodeWithTag("update-window-cancel").assertIsDisplayed().performClick()
            ui.waitUntil(30_000) { updates.state.value is UpdateState.Available }
            scope.launch { updates.checkOnStart(force = true) }
            awaitTag("update-remind")
            ui.onNodeWithTag("update-remind").performClick()
            ui.runOnIdle { assertNull(updates.prompt.value) }
            val restarted = AppUpdateCoordinator(context, scope, source, folder, reminder)
            scope.launch { restarted.checkOnStart() }
            ui.waitUntil(30_000) { restarted.state.value is UpdateState.Available }
            ui.runOnIdle {
                assertNull(restarted.prompt.value)
                restarted.check()
            }
            ui.waitUntil(30_000) { restarted.state.value is UpdateState.Available }
            ui.runOnIdle { assertEquals(5, checks); assertNull(restarted.prompt.value) }
        } finally {
            scope.cancel()
            context.deleteSharedPreferences(id)
            folder.deleteRecursively()
        }
    }
}
